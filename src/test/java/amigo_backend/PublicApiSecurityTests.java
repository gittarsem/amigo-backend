package amigo_backend;

import amigo_backend.entity.Event;
import amigo_backend.enums.Role;
import amigo_backend.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class PublicApiSecurityTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void publicGetEndpointsSucceedWithoutJwtAndHidePrivateAndAdminData() throws Exception {
        String user = signup("PublicUser");
        String admin = signupAdmin();
        String userUsername = JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                                .header("Authorization", "Bearer " + user))
                        .andReturn().getResponse().getContentAsString(),
                "$.username"
        );

        long pendingEventId = createUserEvent(user, "Pending Secret Event");
        long approvedEventId = createUserEvent(user, "Public Approved Event");
        approve(admin, approvedEventId);

        // Unauthenticated GETs succeed
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events")).andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/21"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(21))
                .andExpect(jsonPath("$.createdByUserName").value(nullValue()));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/" + approvedEventId + "/participants"))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/people"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..email").isEmpty());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/clans"))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userName").value(userUsername))
                .andExpect(jsonPath("$.hostedEventsCount").value(1))
                .andExpect(jsonPath("$.upcomingEventsCount").value(1))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hostedEvents[*].id", hasItem((int) approvedEventId)))
                .andExpect(jsonPath("$.hostedEvents[*].id", not(hasItem((int) pendingEventId))));
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/connections"))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/profile/public/" + userUsername))
                .andExpect(status().isOk());

        // Pending event remains hidden to unauthenticated callers
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/" + pendingEventId))
                .andExpect(status().isNotFound());
    }

    @Test
    void protectedEndpointsRejectUnauthenticatedRequests() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/created-by-me")).andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/me/events")).andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/me/participating-events")).andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/events")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/events/21/join")).andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.post("/api/buddies/requests")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"receiverId\":1}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/messages")).andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.put("/api/profile")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }

    private long createUserEvent(String token, String title) throws Exception {
        var start = Event.nowInEventZone().plusDays(10).withNano(0);
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Security test event",
                                  "category": "MUSIC",
                                  "tags": ["music"],
                                  "venueName": "Arena",
                                  "address": "Delhi",
                                  "latitude": 28.61,
                                  "longitude": 77.20,
                                  "startTime": "%s",
                                  "endTime": "%s",
                                  "budget": 500,
                                  "organizerName": "Amigo"
                                }
                                """.formatted(title, start, start.plusHours(3))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) JsonPath.read(body, "$.id")).longValue();
    }

    private void approve(String adminToken, long eventId) throws Exception {
        entityManager.flush();
        long version = ((Number) JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/admin/events/" + eventId)
                                .header("Authorization", "Bearer " + adminToken))
                        .andReturn().getResponse().getContentAsString(),
                "$.eventVersion"
        )).longValue();

        entityManager.flush();
        mockMvc.perform(MockMvcRequestBuilders.post("/api/admin/events/" + eventId + "/approve")
                        .header("Authorization", "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"eventVersion\": " + version + "}"))
                .andExpect(status().isOk());
    }

    private String signup(String firstName) throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "secpub-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "%s", "userName": "secpub%s", "email": "%s", "password": "password123"}
                                """.formatted(firstName, unique, email)))
                .andExpect(status().isCreated());

        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "password123"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        return JsonPath.read(body, "$.accessToken");
    }

    private String signupAdmin() throws Exception {
        String token = signup("Admin");
        String email = JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                                .header("Authorization", "Bearer " + token))
                        .andReturn().getResponse().getContentAsString(),
                "$.email"
        );

        var user = userRepository.findByEmail(email).orElseThrow();
        user.setRole(Role.ADMIN);
        userRepository.saveAndFlush(user);

        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email": "%s", "password": "password123"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        return JsonPath.read(body, "$.accessToken");
    }
}
