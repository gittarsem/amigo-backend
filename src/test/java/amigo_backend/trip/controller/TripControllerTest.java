package amigo_backend.trip.controller;

import amigo_backend.security.JwtService;
import amigo_backend.security.SecurityConfig;
import amigo_backend.security.SecurityCorsConfig;
import amigo_backend.trip.client.TripPlannerException;
import amigo_backend.trip.dto.CreateTripRequestDTO;
import amigo_backend.trip.service.TripService;
import amigo_backend.trip.service.TripStreamService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP layer with the real security configuration: JWT authentication, validation, errors, streaming. */
@WebMvcTest(controllers = TripController.class)
@Import({SecurityConfig.class, SecurityCorsConfig.class, JwtService.class})
@TestPropertySource(properties = {
        "jwt.secret=" + TripControllerTest.SECRET,
        "jwt.access-token-expiration=900000",
        "jwt.refresh-token-expiration=604800000"
})
class TripControllerTest {

    static final String SECRET = "trip-controller-test-secret-0123456789abcdef0123456789";
    private static final String EMAIL = "riya@example.com";
    private static final String TRIP_ID = "21aa3e2ba229";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private TripService tripService;

    @MockitoBean
    private TripStreamService tripStreamService;

    @Test
    void everyTripEndpointNeedsASignedInUser() throws Exception {

        mockMvc.perform(get("/api/trips")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/trips/" + TRIP_ID)).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/trips").contentType(MediaType.APPLICATION_JSON).content("{\"eventId\": 1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/trips/me/data")).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/trips").header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tripService, tripStreamService);
    }

    @Test
    void refreshTokensAreNotAccepted() throws Exception {

        mockMvc.perform(get("/api/trips")
                        .header("Authorization", "Bearer " + jwtService.generateRefreshToken(EMAIL, "USER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tripService);
    }

    @Test
    void expiredTokensAreNotAccepted() throws Exception {

        JwtService expiredIssuer = new JwtService(SECRET, -60_000, 604_800_000);

        mockMvc.perform(get("/api/trips/" + TRIP_ID)
                        .header("Authorization", "Bearer " + expiredIssuer.generateAccessToken(EMAIL, "USER")))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")
                        .header("Authorization", "Bearer " + expiredIssuer.generateAccessToken(EMAIL, "USER")))
                .andExpect(status().isForbidden());

        verifyNoInteractions(tripService, tripStreamService);
    }

    @Test
    void headOnTheStreamNeverOpensAnMlStream() throws Exception {

        mockMvc.perform(head("/api/trips/" + TRIP_ID + "/stream").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM));

        verifyNoInteractions(tripStreamService);
    }

    @Test
    void leavingOrErasingClosesTheUsersOpenStreams() throws Exception {

        when(tripService.leaveTrip(EMAIL, TRIP_ID)).thenReturn(JsonMapper.shared().readTree("{\"trip\": {}}"));
        when(tripService.eraseMyTripData(EMAIL))
                .thenReturn(JsonMapper.shared().readTree("{\"messages_deleted\": 1, \"memberships_removed\": 1}"));

        mockMvc.perform(delete("/api/trips/" + TRIP_ID + "/members/me").header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/trips/me/data").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages_deleted").value(1));

        verify(tripStreamService).closeStreams(EMAIL, TRIP_ID);
        verify(tripStreamService).closeStreams(EMAIL);
    }

    @Test
    void createTripUsesTheIdentityFromTheTokenNotFromTheBody() throws Exception {

        when(tripService.createTrip(eq(EMAIL), any()))
                .thenReturn(JsonMapper.shared().readTree("{\"trip_id\": \"21aa3e2ba229\", \"job_id\": \"j1\"}"));

        mockMvc.perform(post("/api/trips")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"eventId": 9001, "userId": 999, "originCity": "Pune",
                                 "prefs": {"budgetBand": "budget", "extraDays": 2}}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.trip_id").value(TRIP_ID));

        ArgumentCaptor<CreateTripRequestDTO> request = ArgumentCaptor.forClass(CreateTripRequestDTO.class);
        verify(tripService).createTrip(eq(EMAIL), request.capture());
        assertThat(request.getValue().eventId()).isEqualTo(9001L);
        assertThat(request.getValue().prefs().extraDays()).isEqualTo(2);
    }

    @Test
    void invalidPreferencesAreRejectedBeforeTheService() throws Exception {

        mockMvc.perform(post("/api/trips")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventId\": 9001, \"prefs\": {\"budgetBand\": \"luxury\", \"extraDays\": 9}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("budgetBand")))
                .andExpect(jsonPath("$.message", containsString("extraDays")));

        mockMvc.perform(post("/api/trips")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"originCity\": \"Pune\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("eventId")));

        verifyNoInteractions(tripService);
    }

    @Test
    void chatMessagesAreLimitedTo2000Characters() throws Exception {

        mockMvc.perform(post("/api/trips/" + TRIP_ID + "/messages")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"" + "a".repeat(2001) + "\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/trips/" + TRIP_ID + "/messages")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"   \"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(tripService);
    }

    @Test
    void sendingAMessageIsAccepted() throws Exception {

        when(tripService.sendMessage(eq(EMAIL), eq(TRIP_ID), any()))
                .thenReturn(JsonMapper.shared().readTree("{\"turn_id\": \"7205f1c47e45\", \"message_seq\": 2}"));

        mockMvc.perform(post("/api/trips/" + TRIP_ID + "/messages")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"Mujhe sirf veg khana chahiye\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.turn_id").value("7205f1c47e45"));
    }

    @Test
    void plannerErrorsKeepTheirStatusAndMessage() throws Exception {

        when(tripService.getTrip(EMAIL, TRIP_ID)).thenThrow(new TripPlannerException(HttpStatus.CONFLICT,
                "ML_HTTP_409", "the planner is updating this trip; retry in a moment"));

        mockMvc.perform(get("/api/trips/" + TRIP_ID).header("Authorization", bearer()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.message").value("the planner is updating this trip; retry in a moment"));
    }

    @Test
    void voiceNotesAreUploadedAsMultipart() throws Exception {

        when(tripService.transcribeVoice(eq(EMAIL), eq(TRIP_ID), any()))
                .thenReturn(JsonMapper.shared().readTree("{\"text\": \"veg food after the show\"}"));

        mockMvc.perform(multipart("/api/trips/" + TRIP_ID + "/voice")
                        .file(new MockMultipartFile("audio", "note.webm", "audio/webm", new byte[]{1, 2, 3}))
                        .header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("veg food after the show"));
    }

    @Test
    void streamErrorsAreJsonEvenWhenTheClientAsksForAnEventStream() throws Exception {

        when(tripStreamService.open(eq(EMAIL), eq(TRIP_ID), isNull(), anyString(), isNull()))
                .thenThrow(new TripPlannerException(HttpStatus.FORBIDDEN, "ML_HTTP_403",
                        "You are not a member of this trip"));

        mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")
                        .param("untilJob", "2d31a169dbda")
                        .header("Authorization", bearer())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").value("You are not a member of this trip"));
    }

    @Test
    void streamEventsReachTheClientThroughTheAsyncDispatch() throws Exception {

        SseEmitter emitter = new SseEmitter(5_000L);
        when(tripStreamService.open(EMAIL, TRIP_ID, 4, "2d31a169dbda", "12")).thenReturn(emitter);

        MvcResult result = mockMvc.perform(get("/api/trips/" + TRIP_ID + "/stream")
                        .param("after", "4")
                        .param("untilJob", "2d31a169dbda")
                        .header("Last-Event-ID", "12")
                        .header("Authorization", bearer())
                        .accept(MediaType.TEXT_EVENT_STREAM))
                .andExpect(request().asyncStarted())
                .andExpect(header().string("Cache-Control", "no-cache"))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andReturn();

        emitter.send(SseEmitter.event().id("13").name("message")
                .data("{\"text\": \"हो गया: veg only\"}", new MediaType("text", "plain", StandardCharsets.UTF_8)));
        emitter.complete();

        mockMvc.perform(asyncDispatch(result))
                .andExpect(status().isOk());

        assertThat(result.getResponse().getContentType()).startsWith(MediaType.TEXT_EVENT_STREAM_VALUE);
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8))
                .contains("id:13\nevent:message\ndata:{\"text\": \"हो गया: veg only\"}\n\n");
    }

    @Test
    void membersCanLeaveOrBeRemovedById() throws Exception {

        when(tripService.leaveTrip(EMAIL, TRIP_ID)).thenReturn(JsonMapper.shared().readTree("{\"trip\": {}}"));
        when(tripService.removeMember(EMAIL, TRIP_ID, 8L)).thenReturn(JsonMapper.shared().readTree("{\"trip\": {}}"));

        mockMvc.perform(delete("/api/trips/" + TRIP_ID + "/members/me").header("Authorization", bearer()))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/trips/" + TRIP_ID + "/members/8").header("Authorization", bearer()))
                .andExpect(status().isOk());

        verify(tripService).leaveTrip(EMAIL, TRIP_ID);
        verify(tripService).removeMember(EMAIL, TRIP_ID, 8L);
    }

    @Test
    void openingADecisionReturnsCreated() throws Exception {

        when(tripService.openDecision(eq(EMAIL), eq(TRIP_ID), any()))
                .thenReturn(JsonMapper.shared().readTree("{\"decision_id\": \"92d991c4c80f\", \"status\": \"open\"}"));

        mockMvc.perform(post("/api/trips/" + TRIP_ID + "/decisions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\": \"lock\", \"slot\": \"stay\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.decision_id").value("92d991c4c80f"));

        mockMvc.perform(post("/api/trips/" + TRIP_ID + "/decisions")
                        .header("Authorization", bearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\": \"delete_everything\"}"))
                .andExpect(status().isBadRequest());
    }

    private String bearer() {
        return "Bearer " + jwtService.generateAccessToken(EMAIL, "USER");
    }
}
