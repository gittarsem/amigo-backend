package amigo_backend.trip.client;

import amigo_backend.trip.service.TripInputRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * HTTP communication with the ML service's trip planner ({@code /v1/trips/*},
 * API reference section 7). Nothing else: callers pass the signed-in user's
 * id, which the ML service uses for its membership checks.
 *
 * <p>Errors become {@link TripPlannerException} with the status the app
 * should see.
 */
@Slf4j
@Component
public class MlTripClient {

    private static final Set<String> LOOPBACK_HOSTS = Set.of("localhost", "127.0.0.1", "::1", "[::1]");
    private static final String SERVICE_TOKEN_HEADER = "X-Service-Token";
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final int MAX_ERROR_BODY_BYTES = 8 * 1024;

    private final String baseUrl;
    private final String token;
    private final Duration timeout;
    private final RestClient restClient;
    private final RestClient voiceClient;
    private final HttpClient streamClient;

    public MlTripClient(
            @Value("${ml.service.base-url:}") String baseUrl,
            @Value("${ml.service.token:}") String token,
            @Value("${ml.trips.timeout:10s}") Duration timeout,
            @Value("${ml.trips.voice-timeout:30s}") Duration voiceTimeout
    ) {
        this.timeout = timeout;
        this.token = token == null || token.isBlank() ? null : token.trim();

        if (baseUrl == null || baseUrl.isBlank()) {
            log.warn("ml.service.base-url is not set: trip planner endpoints will return 503");
            this.baseUrl = null;
            this.restClient = null;
            this.voiceClient = null;
            this.streamClient = null;
            return;
        }

        this.baseUrl = stripTrailingSlash(baseUrl.trim());
        URI uri = URI.create(this.baseUrl);

        if (!"https".equalsIgnoreCase(uri.getScheme()) && !LOOPBACK_HOSTS.contains(uri.getHost())) {
            log.warn("ML service URL is not HTTPS; the service token would be sent in clear text");
        }

        if (this.token == null && !LOOPBACK_HOSTS.contains(uri.getHost())) {
            // The token is what stops anyone else from calling the ML service as any user.
            log.warn("ML_SERVICE_TOKEN is not set for a non-local ML service: trip calls will fail if the service "
                    + "requires it, and the service must not run without one");
        }

        // Redirects are never followed (the JDK default), so the token cannot leak to another host.
        this.streamClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();

        this.restClient = buildRestClient(timeout);
        this.voiceClient = buildRestClient(voiceTimeout);
    }

    public boolean isEnabled() {
        return restClient != null;
    }

    // ---- 7.1 – 7.5: trips and chat ---------------------------------------------------------------

    /** 7.1. Returns {@code {trip_id, job_id, trip}}. */
    public JsonNode createTrip(Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips", Map.of(), body);
    }

    /** 7.2. The Trip view. */
    public JsonNode getTrip(String tripId, long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}", Map.of("user_id", userId), null, tripId);
    }

    /** 7.3. One stored version. */
    public JsonNode getTripVersion(String tripId, int version, long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}/versions/{version}",
                Map.of("user_id", userId), null, tripId, version);
    }

    /** 7.4. Queues a chat turn; returns {@code {turn_id, message_seq, queued_behind}}. */
    public JsonNode sendMessage(String tripId, long userId, String text) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("user_id", userId);
        body.put("text", text);
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/messages", Map.of(), body, tripId);
    }

    /** 7.5. Chat messages with {@code seq} greater than {@code after}. */
    public JsonNode getMessages(String tripId, long userId, int after) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}/messages",
                query("user_id", userId, "after", after), null, tripId);
    }

    /** 7.6. Speech to text: {@code {text, lang, seconds}}. */
    public JsonNode transcribe(String tripId, long userId, byte[] audio, String filename, MediaType contentType) {

        // A plain multipart map: MultipartBodyBuilder needs Reactive Streams, which this app does not ship.
        HttpHeaders audioHeaders = new HttpHeaders();
        audioHeaders.setContentType(contentType);
        audioHeaders.setContentDispositionFormData("audio", filename);

        MultiValueMap<String, Object> parts = new LinkedMultiValueMap<>();
        parts.add("user_id", Long.toString(userId));
        parts.add("audio", new HttpEntity<>(new ByteArrayResource(audio), audioHeaders));

        return exchangeWithContentType(voiceClient, HttpMethod.POST, "/v1/trips/{tripId}/voice", Map.of(),
                parts, MediaType.MULTIPART_FORM_DATA, tripId);
    }

    // ---- 7.7: progress stream --------------------------------------------------------------------

    /**
     * 7.7. Opens the server-sent-events stream. Returns once the ML service
     * has answered with 200; membership and unknown-trip errors are thrown
     * here, before anything is streamed. The caller must close the stream.
     */
    public TripEventStream openStream(String tripId, long userId, int after, String untilJob, Long lastEventId) {

        requireEnabled();
        TripInputRules.requireId(tripId, "trip id");
        TripInputRules.optionalId(untilJob, "untilJob");

        UriComponentsBuilder uri = UriComponentsBuilder.fromUriString(baseUrl)
                .path("/v1/trips/{tripId}/stream")
                .queryParam("user_id", userId);

        if (after > 0) {
            uri.queryParam("after", after);
        }

        if (untilJob != null) {
            uri.queryParam("until_job", untilJob);
        }

        HttpRequest.Builder request = HttpRequest.newBuilder(uri.encode().buildAndExpand(tripId).toUri())
                .GET()
                // Covers connecting and the response headers; the body is followed by an idle check.
                .timeout(timeout)
                .header("Accept", MediaType.TEXT_EVENT_STREAM_VALUE)
                .header(REQUEST_ID_HEADER, UUID.randomUUID().toString());

        if (token != null) {
            request.header(SERVICE_TOKEN_HEADER, token);
        }

        if (lastEventId != null) {
            request.header("Last-Event-ID", Long.toString(lastEventId));
        }

        HttpResponse<InputStream> response;

        try {
            response = streamClient.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (HttpTimeoutException exception) {
            throw failure(HttpStatus.GATEWAY_TIMEOUT, "ML_TIMEOUT", "The trip planner did not answer in time. Try again",
                    "/v1/trips/{tripId}/stream", exception.getMessage());
        } catch (IOException exception) {
            throw failure(HttpStatus.SERVICE_UNAVAILABLE, "ML_UNAVAILABLE", MlTripErrors.UNAVAILABLE,
                    "/v1/trips/{tripId}/stream", exception.getMessage());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, "ML_INTERRUPTED", MlTripErrors.UNAVAILABLE);
        }

        if (response.statusCode() != 200) {
            String body;

            try (InputStream in = response.body()) {
                body = new String(in.readNBytes(MAX_ERROR_BODY_BYTES), StandardCharsets.UTF_8);
            } catch (IOException exception) {
                body = "";
            }

            throw mapped(response.statusCode(), body, "/v1/trips/{tripId}/stream");
        }

        return new TripEventStream(response.body());
    }

    // ---- 7.8 – 7.13: card actions, costs, reminders ----------------------------------------------

    /** 7.8. Returns {@code {result, trip}}. */
    public JsonNode addItem(String tripId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/items", Map.of(), body, tripId);
    }

    /** 7.9. Returns {@code {result, trip}}. */
    public JsonNode updateItem(String tripId, String itemId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.PATCH, "/v1/trips/{tripId}/items/{itemId}", Map.of(), body,
                tripId, itemId);
    }

    /** 7.10. Returns {@code {result, trip}}. */
    public JsonNode removeItem(String tripId, String itemId, long userId, int ifVersion) {
        return exchange(restClient, HttpMethod.DELETE, "/v1/trips/{tripId}/items/{itemId}",
                query("user_id", userId, "if_version", ifVersion), null, tripId, itemId);
    }

    /** 7.11. Returns {@code {result, trip}}. */
    public JsonNode undo(String tripId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/undo", Map.of(), body, tripId);
    }

    /** 7.12. The Costs object. */
    public JsonNode getCosts(String tripId, long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}/costs", Map.of("user_id", userId), null,
                tripId);
    }

    /** 7.13. {@code {version, reminders[]}}. */
    public JsonNode getTimelineEvents(String tripId, long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}/timeline-events",
                Map.of("user_id", userId), null, tripId);
    }

    /** 7.14. {@code {trips[]}}, newest first. */
    public JsonNode getUserTrips(long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/users/{userId}/trips", Map.of(), null, userId);
    }

    // ---- 7.15 – 7.17: members --------------------------------------------------------------------

    /** 7.15. Returns {@code {result, trip}}. */
    public JsonNode addMember(String tripId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/members", Map.of(), body, tripId);
    }

    /** 7.16. Returns {@code {result, trip}}. Only that member may change their origin city. */
    public JsonNode updateMember(String tripId, long memberId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.PATCH, "/v1/trips/{tripId}/members/{memberId}", Map.of(), body,
                tripId, memberId);
    }

    /** 7.17. Returns {@code {result, trip}}. */
    public JsonNode removeMember(String tripId, long memberId, long userId) {
        return exchange(restClient, HttpMethod.DELETE, "/v1/trips/{tripId}/members/{memberId}",
                Map.of("user_id", userId), null, tripId, memberId);
    }

    // ---- 7.18 – 7.20: votes and group decisions --------------------------------------------------

    /** 7.18. {@code {up, down, by}}. */
    public JsonNode voteItem(String tripId, String itemId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/items/{itemId}/vote", Map.of(), body,
                tripId, itemId);
    }

    /** 7.19. The Decision. */
    public JsonNode openDecision(String tripId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/decisions", Map.of(), body, tripId);
    }

    /** 7.20. The Decision with its new tally and status. */
    public JsonNode voteDecision(String tripId, String decisionId, Map<String, Object> body) {
        return exchange(restClient, HttpMethod.POST, "/v1/trips/{tripId}/decisions/{decisionId}/vote", Map.of(),
                body, tripId, decisionId);
    }

    /** 7.20. {@code {decisions[]}}: the last 50, newest first. */
    public JsonNode listDecisions(String tripId, long userId) {
        return exchange(restClient, HttpMethod.GET, "/v1/trips/{tripId}/decisions", Map.of("user_id", userId), null,
                tripId);
    }

    // ---- 7.22: erasure ---------------------------------------------------------------------------

    /** 7.22. Deletes the user's trip chat messages and memberships. */
    public JsonNode eraseUser(long userId) {
        return exchange(restClient, HttpMethod.DELETE, "/v1/trips/users/{userId}", Map.of(), null, userId);
    }

    // ---- internals -------------------------------------------------------------------------------

    private JsonNode exchange(
            RestClient client,
            HttpMethod method,
            String path,
            Map<String, ?> query,
            Object body,
            Object... uriVariables
    ) {
        return exchangeWithContentType(client, method, path, query, body, MediaType.APPLICATION_JSON, uriVariables);
    }

    private JsonNode exchangeWithContentType(
            RestClient client,
            HttpMethod method,
            String path,
            Map<String, ?> query,
            Object body,
            MediaType contentType,
            Object... uriVariables
    ) {
        requireEnabled();

        // The ML server decodes %2F in paths, so encoding alone would not keep a value inside its segment.
        for (Object variable : uriVariables) {
            if (variable instanceof String text) {
                TripInputRules.requireId(text, "id");
            }
        }

        try {
            RestClient.RequestBodySpec request = client.method(method)
                    .uri(builder -> {
                        builder.path(path);
                        query.forEach(builder::queryParam);
                        return builder.build(uriVariables);
                    })
                    .header(REQUEST_ID_HEADER, UUID.randomUUID().toString());

            if (body != null) {
                request.contentType(contentType).body(body);
            }

            JsonNode response = request.retrieve().body(JsonNode.class);

            if (response == null || response.isNull() || response.isMissingNode()) {
                throw failure(HttpStatus.BAD_GATEWAY, "ML_BAD_RESPONSE",
                        "The trip planner sent an empty answer. Try again", path, "empty body");
            }

            return response;

        } catch (RestClientResponseException exception) {
            throw mapped(exception.getStatusCode().value(), exception.getResponseBodyAsString(), path);

        } catch (ResourceAccessException exception) {
            boolean timedOut = hasCause(exception, HttpTimeoutException.class)
                    || hasCause(exception, SocketTimeoutException.class);

            throw timedOut
                    ? failure(HttpStatus.GATEWAY_TIMEOUT, "ML_TIMEOUT",
                    "The trip planner did not answer in time. Try again", path, exception.getMessage())
                    : failure(HttpStatus.SERVICE_UNAVAILABLE, "ML_UNAVAILABLE", MlTripErrors.UNAVAILABLE, path,
                    exception.getMessage());

        } catch (RestClientException exception) {
            // The read timeout closes the body when it fires after the headers: an I/O failure, not bad JSON.
            if (hasCause(exception, IOException.class)) {
                throw failure(HttpStatus.SERVICE_UNAVAILABLE, "ML_UNAVAILABLE", MlTripErrors.UNAVAILABLE, path,
                        exception.getMessage());
            }
            throw failure(HttpStatus.BAD_GATEWAY, "ML_BAD_RESPONSE",
                    "The trip planner sent an answer we could not read. Try again", path, exception.getMessage());
        }
    }

    private TripPlannerException mapped(int status, String body, String path) {

        TripPlannerException exception = MlTripErrors.fromResponse(status, body);

        if (status == 401) {
            log.error("ML service rejected the service token on {}: check ML_SERVICE_TOKEN", path);
        } else if (status >= 500) {
            log.warn("Trip planner call failed path={} status={} code={}", path, status, exception.getErrorCode());
        } else {
            log.debug("Trip planner refused path={} status={} detail={}", path, status, MlTripErrors.detail(body));
        }

        return exception;
    }

    private static TripPlannerException failure(
            HttpStatus status,
            String code,
            String message,
            String path,
            String reason
    ) {
        log.warn("Trip planner call failed path={} code={} reason={}", path, code, reason);
        return new TripPlannerException(status, code, message);
    }

    private void requireEnabled() {
        if (restClient == null) {
            throw new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, "ML_NOT_CONFIGURED",
                    "The trip planner is not configured");
        }
    }

    private RestClient buildRestClient(Duration readTimeout) {

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(timeout).build()
        );
        requestFactory.setReadTimeout(readTimeout);

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl)
                // Buffering sets Content-Length; the ML service rejects chunked bodies (411).
                .requestFactory(new BufferingClientHttpRequestFactory(requestFactory));

        if (token != null) {
            builder.defaultHeader(SERVICE_TOKEN_HEADER, token);
        }

        return builder.build();
    }

    private static Map<String, Object> query(String name1, Object value1, String name2, Object value2) {
        Map<String, Object> query = new LinkedHashMap<>();
        query.put(name1, value1);
        query.put(name2, value2);
        return query;
    }

    private static boolean hasCause(Throwable throwable, Class<? extends Throwable> type) {
        for (Throwable cause = throwable; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) {
                return true;
            }
        }
        return false;
    }

    private static String stripTrailingSlash(String url) {
        String result = url;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
