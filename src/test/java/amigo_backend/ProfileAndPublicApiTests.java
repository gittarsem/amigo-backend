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

import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProfileAndPublicApiTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void profileImagePersistenceAndValidationWork() throws Exception {
        String token = signup("Alice");

        // Reject temporary local frontend paths
        put("/api/profile", token, """
                {"profileImageUrl": "blob:http://localhost:5173/abc-123"}
                """).andExpect(status().isBadRequest());

        put("/api/profile", token, """
                {"profileImageUrl": "/tmp/avatar.png"}
                """).andExpect(status().isBadRequest());

        // Persist valid https image URL
        String validUrl = "https://res.cloudinary.com/da837ys3f/image/upload/v1/buddysync/profiles/alice.jpg";
        put("/api/profile", token, """
                {
                  "bio": "Music lover",
                  "city": "Delhi",
                  "profileImageUrl": "%s"
                }
                """.formatted(validUrl))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileImageUrl").value(validUrl))
                .andExpect(jsonPath("$.bio").value("Music lover"))
                .andExpect(jsonPath("$.city").value("Delhi"));

        // GET /api/profile returns the persisted image URL
        get("/api/profile", token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileImageUrl").value(validUrl));
    }

    @Test
    void publicProfileAndUserEventsEnforceVisibilityAndHideAdminAndSensitiveData() throws Exception {
        String creator = signup("Bob");
        String viewer = signup("Carol");
        String admin = signupAdmin();

        String creatorUsername = JsonPath.read(
                get("/api/auth/me", creator).andReturn().getResponse().getContentAsString(),
                "$.username"
        );
        String adminUsername = JsonPath.read(
                get("/api/auth/me", admin).andReturn().getResponse().getContentAsString(),
                "$.username"
        );

        String imageUrl = "https://res.cloudinary.com/da837ys3f/image/upload/v1/buddysync/profiles/bob.jpg";
        put("/api/profile", creator, """
                {"bio": "Concert explorer", "city": "Mumbai", "profileImageUrl": "%s"}
                """.formatted(imageUrl)).andExpect(status().isOk());

        put("/api/interests", creator, """
                {"interests": [{"category": "MUSIC", "tag": "EDM"}]}
                """).andExpect(status().isOk());

        long approvedEventId = createUserEvent(creator, "Approved Gig");
        approve(admin, approvedEventId);
        long pendingEventId = createUserEvent(creator, "Pending Gig");

        // Public profile returns public fields + only approved public events; no email/password
        get("/api/profile/public/" + creatorUsername, viewer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value(creatorUsername))
                .andExpect(jsonPath("$.firstName").value("Bob"))
                .andExpect(jsonPath("$.profileImage").value(imageUrl))
                .andExpect(jsonPath("$.bio").value("Concert explorer"))
                .andExpect(jsonPath("$.city").value("Mumbai"))
                .andExpect(jsonPath("$.interests", hasItem("edm")))
                .andExpect(jsonPath("$.publicEvents[*].id", hasItem((int) approvedEventId)))
                .andExpect(jsonPath("$.publicEvents[*].id", not(hasItem((int) pendingEventId))))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andExpect(jsonPath("$.dateOfBirth").doesNotExist());

        // GET /api/users/{username}/events returns upcomingEvents, pastEvents, and hostedEvents
        get("/api/users/" + creatorUsername + "/events", viewer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hostedEvents[*].id", hasItem((int) approvedEventId)))
                .andExpect(jsonPath("$.hostedEvents[*].id", not(hasItem((int) pendingEventId))));

        // Admin personal profile and unknown user return 404
        get("/api/profile/public/" + adminUsername, viewer).andExpect(status().isNotFound());
        get("/api/users/" + adminUsername + "/events", viewer).andExpect(status().isNotFound());
        get("/api/profile/public/nonexistent-user-xyz", viewer).andExpect(status().isNotFound());
    }

    private long createUserEvent(String token, String title) throws Exception {
        var start = Event.nowInEventZone().plusDays(10).withNano(0);
        String json = """
                {
                  "title": "%s",
                  "description": "Public profile test event",
                  "category": "MUSIC",
                  "tags": ["edm"],
                  "venueName": "Test Arena",
                  "address": "Mumbai",
                  "latitude": 19.07,
                  "longitude": 72.87,
                  "startTime": "%s",
                  "endTime": "%s",
                  "budget": 500,
                  "organizerName": "Amigo"
                }
                """.formatted(title, start, start.plusHours(3));

        String body = post("/api/events", token, json)
                .andExpect(status().isCreated())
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

    private String signup(String firstName) throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "proftest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "%s", "userName": "prof%s", "email": "%s", "password": "password123"}
                                """.formatted(firstName, unique, email)))
                .andExpect(status().isCreated());

        return login(email);
    }

    private String signupAdmin() throws Exception {
        String token = signup("Admin");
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

    private ResultActions get(String url, String token) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.get(url)
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions post(String url, String token, String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    private ResultActions put(String url, String token, String json) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.put(url)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }
}
