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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class EventDiscoveryTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void discoveryReturnsApprovedAdminAndUserEventsAndSupportsFilters() throws Exception {
        String admin = signupAdmin();
        String user = signup();

        LocalDate adminDate = Event.nowInEventZone().plusDays(12).toLocalDate();
        LocalDate userDate = Event.nowInEventZone().plusDays(15).toLocalDate();

        // 1. Admin publishes an event via POST /api/admin/events -> immediately APPROVED & discoverable
        String adminBody = post("/api/admin/events", admin, eventJson("Admin Tech Summit", "TECHNOLOGY", "Bengaluru", adminDate))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.sourceType").value("ADMIN"))
                .andReturn().getResponse().getContentAsString();
        long adminEventId = ((Number) JsonPath.read(adminBody, "$.id")).longValue();

        // 2. User creates an event -> stays PENDING_REVIEW (not discoverable yet)
        String userPendingBody = post("/api/events", user, eventJson("User Indie Gig", "MUSIC", "Mumbai", userDate))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_REVIEW"))
                .andExpect(jsonPath("$.sourceType").value("USER"))
                .andReturn().getResponse().getContentAsString();
        long userEventId = ((Number) JsonPath.read(userPendingBody, "$.id")).longValue();

        // Discovery includes adminEventId (and existing DB event 21), excludes pending userEventId
        get("/api/events")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) adminEventId)))
                .andExpect(jsonPath("$[*].id", hasItem(21)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) userEventId))));

        // Approve user event -> now both ADMIN and USER events appear
        approve(admin, userEventId);
        get("/api/events")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItems((int) adminEventId, (int) userEventId)));

        // Category filter
        get("/api/events?category=MUSIC")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) userEventId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) adminEventId))));

        // Source filter
        get("/api/events?source=ADMIN")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) adminEventId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) userEventId))));

        // City filter
        get("/api/events?city=bengaluru")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) adminEventId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) userEventId))));

        // Date filter
        get("/api/events?date=" + userDate)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) userEventId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) adminEventId))));

        // Cancel user event -> excluded from discovery
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/events/" + userEventId)
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk());
        get("/api/events")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", not(hasItem((int) userEventId))));
    }

    private String eventJson(String title, String category, String city, LocalDate date) {
        var start = date.atTime(18, 0);
        return """
                {
                  "title": "%s",
                  "description": "Discovery test event.",
                  "category": "%s",
                  "tags": ["music", "tech"],
                  "venueName": "%s Arena",
                  "address": "Central %s",
                  "latitude": 12.97,
                  "longitude": 77.59,
                  "startTime": "%s",
                  "endTime": "%s",
                  "budget": 500,
                  "organizerName": "Amigo"
                }
                """.formatted(title, category, city, city, start, start.plusHours(3));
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
        post("/api/admin/events/" + eventId + "/approve", adminToken, "{\"eventVersion\": " + version + "}")
                .andExpect(status().isOk());
    }

    private String signup() throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "disctest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Test", "userName": "disc%s", "email": "%s", "password": "password123"}
                                """.formatted(unique, email)))
                .andExpect(status().isCreated());

        return login(email);
    }

    private String signupAdmin() throws Exception {
        String token = signup();
        String email = JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                                .header("Authorization", "Bearer " + token))
                        .andReturn().getResponse().getContentAsString(),
                "$.email"
        );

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

    private ResultActions get(String url) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(url));
    }

    private ResultActions post(String url, String token, String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }
}
