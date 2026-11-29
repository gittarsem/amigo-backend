package amigo_backend.trip.controller;

import amigo_backend.entity.User;
import amigo_backend.repository.UserRepository;
import amigo_backend.security.JwtService;
import amigo_backend.security.SecurityConfig;
import amigo_backend.security.SecurityCorsConfig;
import amigo_backend.trip.FakeMlServer;
import amigo_backend.trip.FakeMlServer.Recorded;
import amigo_backend.trip.client.MlTripClient;
import amigo_backend.trip.service.TripService;
import amigo_backend.trip.service.TripStreamService;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The progress stream end to end: app request -> Spring -> (fake) ML service -> events back to the app. */
@WebMvcTest(controllers = TripController.class)
@Import({SecurityConfig.class, SecurityCorsConfig.class, JwtService.class, TripStreamService.class, MlTripClient.class})
@TestPropertySource(properties = {
        "jwt.secret=trip-stream-relay-test-secret-0123456789abcdef012345",
        "jwt.access-token-expiration=900000",
        "jwt.refresh-token-expiration=604800000"
})
class TripStreamRelayTest {

    private static final String EMAIL = "riya@example.com";
    private static final String TRIP_ID = "21aa3e2ba229";
    private static final FakeMlServer ML;

    static {
        try {
            ML = new FakeMlServer();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @DynamicPropertySource
    static void mlService(DynamicPropertyRegistry registry) {
        registry.add("ml.service.base-url", ML::baseUrl);
        registry.add("ml.service.token", () -> "relay-test-token");
    }

    @AfterAll
    static void stopMl() {
        ML.close();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private TripService tripService;

    @MockitoBean
    private UserRepository userRepository;

    @Test
    void eventsAreRelayedUnchangedAsTheSignedInUser() throws Exception {

        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(User.builder().id(7L).email(EMAIL).build()));
        ML.respondWith(FakeMlServer.eventStream(
                "id: 6\nevent: status\ndata: {\"text\": \"सोच रहा हूँ…\", \"job_id\": \"2d31a169dbda\"}\n\n"
                        + ": keepalive\n\n"
                        + "retry: 5000\n\n"
                        + "id: 7\nevent: done\ndata: {\"job_id\": \"2d31a169dbda\"}\n\n"));

        MvcResult result = mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")
                        .param("untilJob", "2d31a169dbda")
                        .header("Last-Event-ID", "5")
                        .header("Authorization", "Bearer " + jwtService.generateAccessToken(EMAIL, "USER"))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andReturn();

        // The ML side closes after its last event, which ends the app's stream.
        result.getAsyncResult(10_000);
        mockMvc.perform(asyncDispatch(result)).andExpect(status().isOk());

        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEqualTo(
                ":connected\n\n"
                        + "id:6\nevent:status\ndata:{\"text\": \"सोच रहा हूँ…\", \"job_id\": \"2d31a169dbda\"}\n\n"
                        + ":keepalive\n\n"
                        + "id:7\nevent:done\ndata:{\"job_id\": \"2d31a169dbda\"}\n\n");

        Recorded upstream = ML.lastRequest();
        assertThat(upstream.path()).isEqualTo("/v1/trips/" + TRIP_ID + "/stream");
        assertThat(upstream.query()).isEqualTo("user_id=7&until_job=2d31a169dbda");
        assertThat(upstream.header("Last-Event-ID")).isEqualTo("5");
        assertThat(upstream.header("X-Service-Token")).isEqualTo("relay-test-token");
    }

    @Test
    void aMembershipErrorFromTheServiceIsAPlainHttpError() throws Exception {

        when(userRepository.findByEmail(EMAIL)).thenReturn(Optional.of(User.builder().id(8L).email(EMAIL).build()));
        ML.respondWith(FakeMlServer.json(403, "{\"detail\": \"not a member of this trip\"}"));

        mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")
                        .header("Authorization", "Bearer " + jwtService.generateAccessToken(EMAIL, "USER"))
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("You are not a member of this trip"));

        assertThat(ML.lastRequest().query()).isEqualTo("user_id=8");
    }
}
