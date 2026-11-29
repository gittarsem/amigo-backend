package amigo_backend;

import amigo_backend.entity.Event;
import amigo_backend.enums.ParticipationStatus;
import amigo_backend.enums.Role;
import amigo_backend.recommendation.service.MlRecommendationClient;
import amigo_backend.recommendation.service.MlRecommendationClient.MlServiceException;
import amigo_backend.repository.EventParticipantRepository;
import amigo_backend.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EventParticipationIntegrationTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    private static final String EVENT_QUESTION_ANSWERS = """
            "answers": {"eq1": "same_interest", "eq2": "very_important", "eq3": "watch_and_meet", "eq4": "somewhat_important"}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EventParticipantRepository eventParticipantRepository;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private MlRecommendationClient mlRecommendationClient;

    @Test
    void adminEventDirectJoinAndLeaveFlow() throws Exception {
        String admin = signupAdmin();
        String user = signup();

        long eventId = createEvent(admin, "ADMIN");

        // Admin-published event is immediately APPROVED; ADMIN accounts are NOT added as participants
        assertThat(eventParticipantRepository.existsByEventIdAndUserIdAndParticipationStatus(
                eventId, userId(admin), ParticipationStatus.GOING)).isFalse();

        // ADMIN accounts cannot join or request to join events -> 403
        post("/api/events/" + eventId + "/join", admin, null).andExpect(status().isForbidden());
        post("/api/events/" + eventId + "/requests", admin, null).andExpect(status().isForbidden());

        // Initial participant count is 0 and viewer participationStatus is NOT_JOINED
        get("/api/events/" + eventId, user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participantCount").value(0))
                .andExpect(jsonPath("$.attendeeCount").value(0))
                .andExpect(jsonPath("$.participationStatus").value("NOT_JOINED"))
                .andExpect(jsonPath("$.isParticipating").value(false));

        // User cannot submit join request for ADMIN event
        post("/api/events/" + eventId + "/requests", user, null).andExpect(status().isBadRequest());

        // User directly joins ADMIN event -> participantCount becomes 1
        post("/api/events/" + eventId + "/join", user, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.participationStatus").value("GOING"));

        get("/api/events/" + eventId, user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participantCount").value(1))
                .andExpect(jsonPath("$.participationStatus").value("GOING"))
                .andExpect(jsonPath("$.isParticipating").value(true));

        // Attendees endpoint returns wrapped response with non-admin GOING participant without sensitive fields
        get("/api/events/" + eventId + "/participants", user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(eventId))
                .andExpect(jsonPath("$.participantCount").value(1))
                .andExpect(jsonPath("$.participants.length()").value(1))
                .andExpect(jsonPath("$.participants[0].userId").value(userId(user)))
                .andExpect(jsonPath("$.participants[0].participationStatus").value("GOING"))
                .andExpect(jsonPath("$.participants[0].publicProfile.userName").isNotEmpty())
                .andExpect(jsonPath("$..email").isEmpty());

        // Duplicate join is rejected with 409
        post("/api/events/" + eventId + "/join", user, null).andExpect(status().isConflict());

        // Appears in participating events
        get("/api/users/me/participating-events", user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) eventId)));

        // Leave event -> participantCount decrements back to 0
        delete("/api/events/" + eventId + "/leave", user).andExpect(status().isNoContent());

        get("/api/events/" + eventId, user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participantCount").value(0));

        // Leaving again returns 409
        delete("/api/events/" + eventId + "/leave", user).andExpect(status().isConflict());

        // No longer in participating events
        get("/api/users/me/participating-events", user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem((int) eventId))));

        // Re-joining reactivates participation
        post("/api/events/" + eventId + "/join", user, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participationStatus").value("GOING"));
    }

    @Test
    void userEventJoinRequestAcceptRejectCancelAndLeaveFlow() throws Exception {
        String creator = signup();
        String requester = signup();
        String outsider = signup();
        String admin = signupAdmin();

        long eventId = createEvent(creator, "USER");
        approve(admin, eventId);

        // Creator is automatically added as GOING on approval
        get("/api/users/me/participating-events", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) eventId)));

        // Creator cannot request their own event
        post("/api/events/" + eventId + "/requests", creator, null).andExpect(status().isBadRequest());

        // Direct join is blocked for USER events
        post("/api/events/" + eventId + "/join", requester, null).andExpect(status().isBadRequest());

        // Requester submits a join request
        String req1Body = post("/api/events/" + eventId + "/requests", requester, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        long req1Id = ((Number) JsonPath.read(req1Body, "$.id")).longValue();

        // Duplicate pending request -> 409
        post("/api/events/" + eventId + "/requests", requester, null).andExpect(status().isConflict());

        // Non-creator cannot view or manage requests -> 403
        get("/api/events/" + eventId + "/requests", outsider).andExpect(status().isForbidden());
        patch("/api/events/" + eventId + "/requests/" + req1Id + "/accept", outsider).andExpect(status().isForbidden());

        // Outsider cannot cancel someone else's request -> 403
        patch("/api/events/" + eventId + "/requests/" + req1Id + "/cancel", outsider).andExpect(status().isForbidden());

        // Requester cancels pending request
        patch("/api/events/" + eventId + "/requests/" + req1Id + "/cancel", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Requester submits another request after cancellation
        String req2Body = post("/api/events/" + eventId + "/requests", requester, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        long req2Id = ((Number) JsonPath.read(req2Body, "$.id")).longValue();

        // Creator rejects req2
        patch("/api/events/" + eventId + "/requests/" + req2Id + "/reject", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("REJECTED"));

        // No participant created on rejection
        assertThat(eventParticipantRepository.existsByEventIdAndUserIdAndParticipationStatus(
                eventId, userId(requester), ParticipationStatus.GOING)).isFalse();

        // Requester submits req3 after rejection
        String req3Body = post("/api/events/" + eventId + "/requests", requester, null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        long req3Id = ((Number) JsonPath.read(req3Body, "$.id")).longValue();

        // Request history contains all 3 requests
        get("/api/events/" + eventId + "/requests", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3));

        // Mismatched eventId in URL -> 400
        long otherEventId = createEvent(creator, "USER");
        approve(admin, otherEventId);
        patch("/api/events/" + otherEventId + "/requests/" + req3Id + "/accept", creator)
                .andExpect(status().isBadRequest());

        // Creator accepts req3
        patch("/api/events/" + eventId + "/requests/" + req3Id + "/accept", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        // Requester is now GOING and appears in participating-events
        get("/api/users/me/participating-events", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) eventId)));

        // Accepted user can leave
        delete("/api/events/" + eventId + "/leave", requester).andExpect(status().isNoContent());
        get("/api/users/me/participating-events", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem((int) eventId))));
    }

    @Test
    void recommendationIncludesOnlyGoingParticipantsAndExcludesPendingOrLeft() throws Exception {
        when(mlRecommendationClient.recommend(any(), anyString()))
                .thenThrow(new MlServiceException("ML_HTTP_503", "unavailable"));

        String creator = signup();
        String goingUser = signup();
        String pendingUser = signup();
        String leftUser = signup();
        String admin = signupAdmin();

        long eventId = createEvent(creator, "USER");
        approve(admin, eventId);

        // goingUser: request + accept -> GOING
        long goingReqId = requestJoin(goingUser, eventId);
        patch("/api/events/" + eventId + "/requests/" + goingReqId + "/accept", creator).andExpect(status().isOk());

        // pendingUser: request only -> PENDING (not GOING)
        requestJoin(pendingUser, eventId);

        // leftUser: request + accept + leave -> LEFT (not GOING)
        long leftReqId = requestJoin(leftUser, eventId);
        patch("/api/events/" + eventId + "/requests/" + leftReqId + "/accept", creator).andExpect(status().isOk());
        delete("/api/events/" + eventId + "/leave", leftUser).andExpect(status().isNoContent());

        // Everyone saves event-specific preferences
        savePreferences(creator, eventId, 28.61, 77.20);
        savePreferences(goingUser, eventId, 28.62, 77.21);
        savePreferences(pendingUser, eventId, 28.61, 77.20);
        savePreferences(leftUser, eventId, 28.61, 77.20);

        long goingId = userId(goingUser);
        long pendingId = userId(pendingUser);
        long leftId = userId(leftUser);

        post("/api/recommendations/buddies", creator, "{\"eventId\": " + eventId + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.buddies.length()").value(1))
                .andExpect(jsonPath("$.buddies[0].userId").value(goingId))
                .andExpect(jsonPath("$.buddies[*].userId", not(hasItem((int) pendingId))))
                .andExpect(jsonPath("$.buddies[*].userId", not(hasItem((int) leftId))));
    }

    // ---- helpers ----

    private long createEvent(String token, String expectedSourceType) throws Exception {
        var start = Event.nowInEventZone().plusDays(10).withNano(0);
        String json = """
                {
                  "title": "BuddySync Test Event",
                  "description": "Integration test event",
                  "category": "MUSIC",
                  "tags": ["edm", "music"],
                  "venueName": "Test Arena",
                  "address": "Test Address",
                  "latitude": 28.61,
                  "longitude": 77.20,
                  "startTime": "%s",
                  "endTime": "%s",
                  "budget": 1000,
                  "organizerName": "Organizer",
                  "officialUrl": "https://example.com/event"
                }
                """.formatted(start, start.plusHours(4));

        String body = post("/api/events", token, json)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sourceType").value(expectedSourceType))
                .andReturn().getResponse().getContentAsString();

        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void approve(String adminToken, long eventId) throws Exception {
        entityManager.flush();
        long version = ((Number) JsonPath.read(
                get("/api/admin/events/" + eventId, adminToken).andReturn().getResponse().getContentAsString(),
                "$.eventVersion"
        )).longValue();

        entityManager.flush();
        post("/api/admin/events/" + eventId + "/approve", adminToken, "{\"eventVersion\": " + version + "}")
                .andExpect(status().isOk());
    }

    private long requestJoin(String token, long eventId) throws Exception {
        String body = post("/api/events/" + eventId + "/requests", token, null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void savePreferences(String token, long eventId, double lat, double lng) throws Exception {
        put("/api/events/" + eventId + "/preferences", token,
                "{" + EVENT_QUESTION_ANSWERS + ", \"originLatitude\": " + lat + ", \"originLongitude\": " + lng + "}")
                .andExpect(status().isOk());
    }

    private String signup() throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "parttest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Test", "userName": "part%s", "email": "%s", "password": "password123"}
                                """.formatted(unique, email)))
                .andExpect(status().isCreated());

        return login(email);
    }

    private String signupAdmin() throws Exception {
        String token = signup();
        String email = JsonPath.read(get("/api/auth/me", token).andReturn().getResponse().getContentAsString(), "$.email");

        var user = userRepository.findByEmail(email).orElseThrow();
        user.setRole(Role.ADMIN);
        userRepository.saveAndFlush(user);

        return login(email);
    }

    private String login(String email) throws Exception {
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "password123"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        return JsonPath.read(body, "$.accessToken");
    }

    private long userId(String token) throws Exception {
        return ((Number) JsonPath.read(
                get("/api/auth/me", token).andReturn().getResponse().getContentAsString(), "$.id"
        )).longValue();
    }

    private ResultActions get(String url, String token) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(url)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions post(String url, String token, String json) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.post(url)
                .header("Authorization", "Bearer " + token);
        if (json != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(request);
    }

    private ResultActions put(String url, String token, String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.put(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private ResultActions patch(String url, String token) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.patch(url)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions delete(String url, String token) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.delete(url)
                .header("Authorization", "Bearer " + token));
    }
}
