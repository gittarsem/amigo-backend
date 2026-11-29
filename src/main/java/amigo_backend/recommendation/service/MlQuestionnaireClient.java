package amigo_backend.recommendation.service;


import tools.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
public class MlQuestionnaireClient {

    private static final Set<String> LOOPBACK_HOSTS =
            Set.of("localhost", "127.0.0.1", "::1", "[::1]");

    private final RestClient client;

    public MlQuestionnaireClient(
            @Value("${ml.service.base-url:}") String baseUrl,
            @Value("${ml.service.token:}") String token,
            @Value("${ml.service.timeout:1s}") Duration timeout
    ) {
        if (baseUrl == null || baseUrl.isBlank()) {
            this.client = null;
            log.warn("ML service URL is not configured; questionnaire endpoints will return 503");
            return;
        }

        URI uri = URI.create(baseUrl.trim());

        if (!"https".equalsIgnoreCase(uri.getScheme())
                && !LOOPBACK_HOSTS.contains(uri.getHost())) {
            log.warn("ML service URL is not HTTPS; X-Service-Token may be sent without transport encryption");
        }

        JdkClientHttpRequestFactory factory =
                new JdkClientHttpRequestFactory(
                        HttpClient.newBuilder()
                                .connectTimeout(timeout)
                                .build()
                );

        factory.setReadTimeout(timeout);

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(
                        new BufferingClientHttpRequestFactory(factory)
                );

        if (token != null && !token.isBlank()) {
            builder.defaultHeader("X-Service-Token", token.trim());
        }

        this.client = builder.build();
    }

    public JsonNode getFirstTimeQuestions() {
        return get("/v1/match/questionnaire/first-time");
    }

    public JsonNode getEventSpecificQuestions() {
        return get("/v1/match/questionnaire/event-specific");
    }

    public JsonNode getDefaultWeights(Long userId) {
        return get("/v1/match/users/" + userId + "/weights");
    }

    public JsonNode submitFirstTimeAnswers(
            Long userId,
            Map<String, String> answers,
            Map<String, Double> customWeights
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("answers", answers);
        payload.put("custom_weights", customWeights);

        return post(
                "/v1/match/users/" + userId + "/weights/first-time",
                payload
        );
    }

    public void reconduct(Long userId) {
        postWithoutResponse(
                "/v1/match/users/" + userId + "/weights/reconduct",
                Map.of()
        );
    }

    public JsonNode getEventWeights(Long userId, Long eventId) {
        return get(
                "/v1/match/users/" + userId
                        + "/events/" + eventId + "/weights"
        );
    }

    public void submitEventWeights(
            Long userId,
            Long eventId,
            Object request
    ) {
        postWithoutResponse(
                "/v1/match/users/" + userId
                        + "/events/" + eventId + "/weights",
                request
        );
    }

    public boolean isEnabled() {
        return client != null;
    }

    private JsonNode get(String path) {
        requireEnabled();

        try {
            JsonNode result = client.get()
                    .uri(path)
                    .retrieve()
                    .body(JsonNode.class);

            if (result == null) {
                throw new MlQuestionnaireException(
                        "ML returned an empty response"
                );
            }

            return result;

        } catch (RestClientResponseException ex) {
            throw new MlQuestionnaireException(
                    "ML questionnaire endpoint returned HTTP "
                            + ex.getStatusCode().value(),
                    ex
            );

        } catch (ResourceAccessException ex) {
            boolean timeout =
                    ex.getCause() instanceof HttpTimeoutException;

            throw new MlQuestionnaireException(
                    timeout
                            ? "ML questionnaire request timed out"
                            : "ML service is unavailable",
                    ex
            );
        }
    }

    private JsonNode post(String path, Object body) {
        requireEnabled();

        try {
            JsonNode result = client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);

            if (result == null) {
                throw new MlQuestionnaireException(
                        "ML returned an empty response"
                );
            }

            return result;

        } catch (RestClientResponseException ex) {
            throw new MlQuestionnaireException(
                    "ML questionnaire endpoint returned HTTP "
                            + ex.getStatusCode().value(),
                    ex
            );

        } catch (ResourceAccessException ex) {
            boolean timeout =
                    ex.getCause() instanceof HttpTimeoutException;

            throw new MlQuestionnaireException(
                    timeout
                            ? "ML questionnaire request timed out"
                            : "ML service is unavailable",
                    ex
            );
        }
    }

    private void postWithoutResponse(String path, Object body) {
        requireEnabled();

        try {
            client.post()
                    .uri(path)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();

        } catch (RestClientResponseException ex) {
            throw new MlQuestionnaireException(
                    "ML questionnaire endpoint returned HTTP "
                            + ex.getStatusCode().value(),
                    ex
            );

        } catch (ResourceAccessException ex) {
            boolean timeout =
                    ex.getCause() instanceof HttpTimeoutException;

            throw new MlQuestionnaireException(
                    timeout
                            ? "ML questionnaire request timed out"
                            : "ML service is unavailable",
                    ex
            );
        }
    }

    private void requireEnabled() {
        if (client == null) {
            throw new MlQuestionnaireException(
                    "ML_SERVICE_NOT_CONFIGURED"
            );
        }
    }

    public static class MlQuestionnaireException
            extends RuntimeException {

        public MlQuestionnaireException(String message) {
            super(message);
        }

        public MlQuestionnaireException(
                String message,
                Throwable cause
        ) {
            super(message, cause);
        }
    }
}
