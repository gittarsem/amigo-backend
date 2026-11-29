package amigo_backend;

import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Event;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.Role;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.NotificationService;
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
class PublicConnectionsAndDiscoveryTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private EntityManager entityManager;

    @Test
    void publicUserProfileConnectionsAndRemoveConnectionWork() throws Exception {
        String alice = signup("Alice");
        String bob = signup("Bob");
        String viewer = signup("Viewer");
        String admin = signupAdmin();

        long bobId = userId(bob);
        String aliceUsername = username(alice);
        String adminUsername = username(admin);

        // Connect Alice and Bob
        String reqBody = post("/api/buddies/requests", alice, "{\"receiverId\": " + bobId + "}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long reqId = ((Number) JsonPath.read(reqBody, "$.id")).longValue();
        patch("/api/buddies/requests/" + reqId + "/accept", bob).andExpect(status().isOk());

        // Non-owner viewer fetches /api/users/{username}/profile -> 200 without sensitive fields
        get("/api/users/" + aliceUsername + "/profile", viewer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userName").value(aliceUsername))
                .andExpect(jsonPath("$.amigosCount").value(1))
                .andExpect(jsonPath("$.email").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist());

        // Admin personal profile -> 404
        get("/api/users/" + adminUsername + "/profile", viewer).andExpect(status().isNotFound());
        get("/api/users/" + adminUsername + "/connections", viewer).andExpect(status().isNotFound());

        // Public connections for Alice -> includes Bob
        get("/api/users/" + aliceUsername + "/connections", viewer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(bobId));

        // Remove connection cleanly -> 204, then 404 if removed again
        delete("/api/connections/" + bobId, alice).andExpect(status().isNoContent());
        delete("/api/connections/" + bobId, alice).andExpect(status().isNotFound());

        get("/api/users/" + aliceUsername + "/connections", viewer)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void discoveryFiltersBudgetDateRangeSortAndAdminAnonymizationWork() throws Exception {
        String admin = signupAdmin();
        LocalDate date1 = Event.nowInEventZone().plusDays(20).toLocalDate();
        LocalDate date2 = Event.nowInEventZone().plusDays(25).toLocalDate();

        // Free admin event with blank organizerName -> anonymized creator & organizerName="My Amigo"
        String freeBody = post("/api/admin/events", admin, eventJson("Free Admin Event", 0, date1, null))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long freeId = ((Number) JsonPath.read(freeBody, "$.id")).longValue();

        String paidBody = post("/api/admin/events", admin, eventJson("Paid Admin Event", 1500, date2, "LiveCo"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long paidId = ((Number) JsonPath.read(paidBody, "$.id")).longValue();

        // Anonymized ADMIN details + freeOnly + maxBudget + startDate/endDate + sourceType
        get("/api/events?sourceType=ADMIN&freeOnly=true&startDate=" + date1 + "&endDate=" + date2, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) freeId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) paidId))))
                .andExpect(jsonPath("$[?(@.id == " + freeId + ")].organizerName", hasItem("My Amigo")))
                .andExpect(jsonPath("$[?(@.id == " + freeId + ")].createdByUserName", hasItem(nullValue())));

        get("/api/events?maxBudget=500&sort=popular", null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) freeId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) paidId))));
    }

    @Test
    void notificationsPostReadAllAndDeleteAllWork() throws Exception {
        String user = signup("NotifUser");
        long id = userId(user);

        notificationService.createNotification(new NotificationTriggerEvent(
                id, null, NotificationType.SYSTEM, "Sys 1", "Msg 1", null, "SYSTEM"));
        notificationService.createNotification(new NotificationTriggerEvent(
                id, null, NotificationType.SYSTEM, "Sys 2", "Msg 2", null, "SYSTEM"));

        post("/api/notifications/read-all", user, null).andExpect(status().isNoContent());

        get("/api/notifications/unread-count", user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        delete("/api/notifications", user).andExpect(status().isNoContent());

        get("/api/notifications", user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    private String eventJson(String title, int budget, LocalDate date, String organizerName) {
        var start = date.atTime(18, 0);
        return """
                {
                  "title": "%s",
                  "description": "Filter test event.",
                  "category": "MUSIC",
                  "tags": ["music"],
                  "venueName": "Arena",
                  "address": "Delhi",
                  "latitude": 28.61,
                  "longitude": 77.20,
                  "startTime": "%s",
                  "endTime": "%s",
                  "budget": %d,
                  "organizerName": %s
                }
                """.formatted(title, start, start.plusHours(3), budget,
                organizerName == null ? "null" : "\"" + organizerName + "\"");
    }

    private String signup(String firstName) throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "pcdtest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "%s", "userName": "pcd%s", "email": "%s", "password": "password123"}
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

    private long userId(String token) throws Exception {
        return ((Number) JsonPath.read(
                get("/api/auth/me", token).andReturn().getResponse().getContentAsString(), "$.id"
        )).longValue();
    }

    private String username(String token) throws Exception {
        return JsonPath.read(
                get("/api/auth/me", token).andReturn().getResponse().getContentAsString(), "$.username"
        );
    }

    private ResultActions get(String url, String token) throws Exception {
        var req = MockMvcRequestBuilders.get(url);
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(req);
    }

    private ResultActions post(String url, String token, String json) throws Exception {
        var req = MockMvcRequestBuilders.post(url).header("Authorization", "Bearer " + token);
        if (json != null) {
            req.contentType(MediaType.APPLICATION_JSON).content(json);
        }
        return mockMvc.perform(req);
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
