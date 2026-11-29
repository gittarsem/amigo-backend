package amigo_backend.trip.client;

import amigo_backend.common.exception.ApiException;
import amigo_backend.trip.FakeMlServer;
import amigo_backend.trip.FakeMlServer.Recorded;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

class MlTripClientTest {

    private FakeMlServer server;
    private MlTripClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new FakeMlServer();
        client = new MlTripClient(server.baseUrl(), "test-token", Duration.ofSeconds(2), Duration.ofSeconds(2));
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void createTripPostsJsonWithTheServiceTokenAndAContentLength() {

        server.respondWith(FakeMlServer.json(202,
                "{\"trip_id\": \"21aa3e2ba229\", \"job_id\": \"2d31a169dbda\", \"trip\": {\"version\": 0}}"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("event_id", 9001L);
        body.put("user_id", 7L);
        body.put("origin_city", "Pune");
        body.put("first_name", "रिया");

        JsonNode response = client.createTrip(body);

        assertThat(response.path("trip_id").asString()).isEqualTo("21aa3e2ba229");
        assertThat(response.path("job_id").asString()).isEqualTo("2d31a169dbda");

        Recorded request = server.lastRequest();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.path()).isEqualTo("/v1/trips");
        assertThat(request.header("X-Service-Token")).isEqualTo("test-token");
        assertThat(request.header("X-Request-Id")).isNotBlank();
        assertThat(request.header("Content-Type")).startsWith(MediaType.APPLICATION_JSON_VALUE);
        // The ML service refuses chunked bodies (411).
        assertThat(request.header("Transfer-Encoding")).isNull();
        assertThat(request.header("Content-Length")).isEqualTo(String.valueOf(request.body().length));

        JsonNode sent = JsonMapper.shared().readTree(request.bodyText());
        assertThat(sent.path("event_id").asLong()).isEqualTo(9001);
        assertThat(sent.path("user_id").asLong()).isEqualTo(7);
        assertThat(sent.path("origin_city").asString()).isEqualTo("Pune");
        assertThat(sent.path("first_name").asString()).isEqualTo("रिया");
    }

    @Test
    void readsPassTheUserIdAsAQueryParameter() {

        server.respondWith(FakeMlServer.json(200, "{\"trip_id\": \"21aa3e2ba229\", \"version\": 5}"));

        JsonNode trip = client.getTrip("21aa3e2ba229", 7);

        assertThat(trip.path("version").asInt()).isEqualTo(5);
        Recorded request = server.lastRequest();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.path()).isEqualTo("/v1/trips/21aa3e2ba229");
        assertThat(request.query()).isEqualTo("user_id=7");
        assertThat(request.header("X-Service-Token")).isEqualTo("test-token");
    }

    @Test
    void everyEndpointUsesTheDocumentedMethodAndPath() {

        server.respondWith(FakeMlServer.json(200, "{\"ok\": true}"));
        Map<String, Object> body = Map.of("user_id", 7);

        client.getTripVersion("t1", 2, 7);
        client.sendMessage("t1", 7, "veg only please");
        client.getMessages("t1", 7, 3);
        client.addItem("t1", body);
        client.updateItem("t1", "i1", body);
        client.removeItem("t1", "i1", 7, 4);
        client.undo("t1", body);
        client.getCosts("t1", 7);
        client.getTimelineEvents("t1", 7);
        client.getUserTrips(7);
        client.addMember("t1", body);
        client.updateMember("t1", 7, body);
        client.removeMember("t1", 8, 7);
        client.voteItem("t1", "i1", body);
        client.openDecision("t1", body);
        client.voteDecision("t1", "d1", body);
        client.listDecisions("t1", 7);
        client.eraseUser(7);

        List<String> calls = new ArrayList<>();
        for (Recorded request : server.requests()) {
            calls.add(request.method() + " " + request.path() + (request.query() == null ? "" : "?" + request.query()));
        }

        assertThat(calls).containsExactly(
                "GET /v1/trips/t1/versions/2?user_id=7",
                "POST /v1/trips/t1/messages",
                "GET /v1/trips/t1/messages?user_id=7&after=3",
                "POST /v1/trips/t1/items",
                "PATCH /v1/trips/t1/items/i1",
                "DELETE /v1/trips/t1/items/i1?user_id=7&if_version=4",
                "POST /v1/trips/t1/undo",
                "GET /v1/trips/t1/costs?user_id=7",
                "GET /v1/trips/t1/timeline-events?user_id=7",
                "GET /v1/trips/users/7/trips",
                "POST /v1/trips/t1/members",
                "PATCH /v1/trips/t1/members/7",
                "DELETE /v1/trips/t1/members/8?user_id=7",
                "POST /v1/trips/t1/items/i1/vote",
                "POST /v1/trips/t1/decisions",
                "POST /v1/trips/t1/decisions/d1/vote",
                "GET /v1/trips/t1/decisions?user_id=7",
                "DELETE /v1/trips/users/7"
        );

        Recorded message = server.requests().get(1);
        assertThat(JsonMapper.shared().readTree(message.bodyText()).path("text").asString())
                .isEqualTo("veg only please");
    }

    @Test
    void malformedIdsNeverReachTheService() {

        // The ML server decodes %2F, so an encoded slash would still pick another route there.
        assertThatThrownBy(() -> client.getTrip("../users/5", 7))
                .isInstanceOf(ApiException.class)
                .hasMessage("Invalid id");
        assertThatThrownBy(() -> client.voteDecision("t1", "users/7/trips", Map.of()))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> client.openStream("t1", 7, 0, "job&user_id=8", null))
                .isInstanceOf(ApiException.class);

        assertThat(server.requests()).isEmpty();
    }

    @Test
    void aConnectionThatDropsMidBodyIsUnavailableNotABadAnswer() {

        server.respondWith((exchange, request) -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 1_000);
            exchange.getResponseBody().write("{\"trip_id\": \"t".getBytes(StandardCharsets.UTF_8));
            exchange.getResponseBody().flush();
            // The exchange is closed before the promised 1000 bytes: the body is cut short.
        });

        TripPlannerException exception = catchThrowableOfType(TripPlannerException.class,
                () -> client.getTrip("t1", 7));

        assertThat(exception.getStatus().value()).isIn(503, 504);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "400 | {\"detail\": \"hotels go in 'stay' and only hotels go there\"} | 400 | hotels go in 'stay' and only hotels go there",
            "401 | {\"detail\": \"missing or wrong X-Service-Token\"}           | 503 | The trip planner is not available right now. Try again in a few minutes",
            "403 | {\"detail\": \"not a member of this trip\"}                  | 403 | You are not a member of this trip",
            "404 | {\"detail\": \"unknown trip\"}                               | 404 | Trip not found",
            "404 | {\"detail\": \"unknown event\"}                              | 404 | The trip planner does not have this event yet",
            "409 | {\"detail\": \"stale version 0: the trip is at v4; refetch\"} | 409 | stale version 0: the trip is at v4; refetch",
            "422 | {\"detail\": [{\"loc\": [\"body\", \"text\"], \"msg\": \"too long\"}]} | 422 | The trip planner rejected the request",
            "429 | {\"detail\": \"message limit reached for this trip (20)\"}  | 429 | message limit reached for this trip (20)",
            "503 | {\"detail\": \"no catalog for Chennai: run python -m trip_planner.catalog Chennai\"} | 503 | Trip planning is not available in Chennai yet",
            "503 | {\"detail\": \"trip planner storage not configured: set DATABASE_URL\"} | 503 | The trip planner is not available right now. Try again in a few minutes",
            "500 | Internal Server Error                                        | 502 | The trip planner could not handle the request. Try again"
    })
    void errorsKeepUserFacingDetailsAndHideInternalOnes(int mlStatus, String body, int status, String message) {

        server.respondWith(FakeMlServer.json(mlStatus, body.strip()));

        TripPlannerException exception = catchThrowableOfType(TripPlannerException.class,
                () -> client.getTrip("t1", 7));

        assertThat(exception.getStatus().value()).isEqualTo(status);
        assertThat(exception.getMessage()).isEqualTo(message);
        assertThat(exception.getErrorCode()).isEqualTo("ML_HTTP_" + mlStatus);
    }

    @Test
    void aSlowServiceBecomesAGatewayTimeout() {

        MlTripClient impatient = new MlTripClient(server.baseUrl(), "", Duration.ofMillis(300), Duration.ofMillis(300));
        server.respondWith((exchange, request) -> {
            try {
                Thread.sleep(2_000);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            FakeMlServer.json(200, "{}").respond(exchange, request);
        });

        TripPlannerException exception = catchThrowableOfType(TripPlannerException.class,
                () -> impatient.getTrip("t1", 7));

        assertThat(exception.getStatus().value()).isEqualTo(504);
        assertThat(exception.getErrorCode()).isEqualTo("ML_TIMEOUT");
    }

    @Test
    void anUnreachableServiceBecomesServiceUnavailable() throws IOException {

        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        MlTripClient unreachable = new MlTripClient("http://127.0.0.1:" + closedPort, "", Duration.ofSeconds(1),
                Duration.ofSeconds(1));

        TripPlannerException exception = catchThrowableOfType(TripPlannerException.class,
                () -> unreachable.getTrip("t1", 7));

        assertThat(exception.getStatus().value()).isEqualTo(503);
        assertThat(exception.getErrorCode()).isEqualTo("ML_UNAVAILABLE");
    }

    @Test
    void withoutABaseUrlEveryCallIsServiceUnavailable() {

        MlTripClient notConfigured = new MlTripClient("", "", Duration.ofSeconds(1), Duration.ofSeconds(1));

        assertThat(notConfigured.isEnabled()).isFalse();
        assertThatThrownBy(() -> notConfigured.getTrip("t1", 7))
                .isInstanceOf(TripPlannerException.class)
                .satisfies(error -> assertThat(((TripPlannerException) error).getErrorCode())
                        .isEqualTo("ML_NOT_CONFIGURED"));
        assertThatThrownBy(() -> notConfigured.openStream("t1", 7, 0, null, null))
                .isInstanceOf(TripPlannerException.class);
    }

    @Test
    void withoutATokenNoTokenHeaderIsSent() {

        MlTripClient tokenless = new MlTripClient(server.baseUrl(), "  ", Duration.ofSeconds(2), Duration.ofSeconds(2));

        tokenless.getUserTrips(7);

        assertThat(server.lastRequest().header("X-Service-Token")).isNull();
    }

    @Test
    void voiceIsSentAsMultipartWithTheUserIdAndAudioParts() {

        server.respondWith(FakeMlServer.json(200, "{\"text\": \"veg food after the show\", \"lang\": \"english\"}"));
        byte[] audio = "fake-webm-bytes".getBytes(StandardCharsets.UTF_8);

        JsonNode result = client.transcribe("t1", 7, audio, "voice.webm", MediaType.parseMediaType("audio/webm"));

        assertThat(result.path("text").asString()).isEqualTo("veg food after the show");

        Recorded request = server.lastRequest();
        assertThat(request.path()).isEqualTo("/v1/trips/t1/voice");
        assertThat(request.header("Content-Type")).startsWith("multipart/form-data");
        assertThat(request.header("Content-Length")).isEqualTo(String.valueOf(request.body().length));

        String body = request.bodyText();
        assertThat(body).contains("name=\"user_id\"");
        assertThat(body).containsPattern("name=\"user_id\"[\\s\\S]*?\\r\\n\\r\\n7\\r\\n");
        assertThat(body).contains("name=\"audio\"; filename=\"voice.webm\"");
        assertThat(body).contains("Content-Type: audio/webm");
        assertThat(body).contains("fake-webm-bytes");
    }

    @Test
    void openStreamPassesResumeInformationAndReadsEventLines() throws IOException {

        server.respondWith(FakeMlServer.eventStream(
                "id: 6\nevent: status\ndata: {\"text\": \"Thinking…\", \"job_id\": \"2d31a169dbda\"}\n\n"
                        + ": keepalive\n\n"));

        List<String> lines = new ArrayList<>();

        try (TripEventStream stream = client.openStream("21aa3e2ba229", 7, 3, "2d31a169dbda", 5L)) {
            String line;
            while ((line = stream.readLine()) != null) {
                lines.add(line);
            }
        }

        assertThat(lines).containsExactly(
                "id: 6",
                "event: status",
                "data: {\"text\": \"Thinking…\", \"job_id\": \"2d31a169dbda\"}",
                "",
                ": keepalive",
                ""
        );

        Recorded request = server.lastRequest();
        assertThat(request.path()).isEqualTo("/v1/trips/21aa3e2ba229/stream");
        assertThat(request.query()).isEqualTo("user_id=7&after=3&until_job=2d31a169dbda");
        assertThat(request.header("Last-Event-ID")).isEqualTo("5");
        assertThat(request.header("Accept")).isEqualTo("text/event-stream");
        assertThat(request.header("X-Service-Token")).isEqualTo("test-token");
    }

    @Test
    void openStreamReportsMembershipErrorsBeforeStreaming() {

        server.respondWith(FakeMlServer.json(403, "{\"detail\": \"not a member of this trip\"}"));

        TripPlannerException exception = catchThrowableOfType(TripPlannerException.class,
                () -> client.openStream("21aa3e2ba229", 8, 0, null, null));

        assertThat(exception.getStatus().value()).isEqualTo(403);
        assertThat(server.lastRequest().query()).isEqualTo("user_id=8");
    }
}
