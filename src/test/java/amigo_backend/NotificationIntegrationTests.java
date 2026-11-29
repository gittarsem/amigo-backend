package amigo_backend;

import amigo_backend.dto.notification.NotificationTriggerEvent;
import amigo_backend.entity.Event;
import amigo_backend.enums.NotificationType;
import amigo_backend.enums.Role;
import amigo_backend.repository.EventRepository;
import amigo_backend.repository.EventVerificationRepository;
import amigo_backend.repository.NotificationRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.NotificationService;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class NotificationIntegrationTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private NotificationService notificationService;

    @Autowired
    private NotificationRepository notificationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventVerificationRepository eventVerificationRepository;

    private final List<Long> createdUserIds = new ArrayList<>();
    private final List<Long> createdEventIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (Long eventId : createdEventIds) {
            eventVerificationRepository.findByEventId(eventId).ifPresent(eventVerificationRepository::delete);
            eventRepository.findById(eventId).ifPresent(eventRepository::delete);
        }
        for (Long userId : createdUserIds) {
            userRepository.findById(userId).ifPresent(userRepository::delete);
        }
        createdEventIds.clear();
        createdUserIds.clear();
    }

    @Test
    void eventJoinRequestAcceptUnreadCountReadAllDeleteAndSecurityWork() throws Exception {
        String creator = signup();
        String requester = signup();
        String outsider = signup();
        String admin = signupAdmin();

        long creatorId = userId(creator);
        long requesterId = userId(requester);

        // Create and approve USER event
        long eventId = createUserEvent(creator);
        approve(admin, eventId);

        // 1. Requester sends join request -> Creator receives EVENT_JOIN_REQUEST notification
        String reqBody = post("/api/events/" + eventId + "/requests", requester, null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long requestId = ((Number) JsonPath.read(reqBody, "$.id")).longValue();

        get("/api/notifications/unread-count", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));

        String creatorNotifs = get("/api/notifications?type=EVENT_JOIN_REQUEST&page=0&size=20", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].type").value("EVENT_JOIN_REQUEST"))
                .andExpect(jsonPath("$.content[0].read").value(false))
                .andReturn().getResponse().getContentAsString();
        String creatorNotifId = JsonPath.read(creatorNotifs, "$.content[0].id");

        // 2. Other user cannot read/mark/delete creator's notification -> 403
        patch("/api/notifications/" + creatorNotifId + "/read", outsider).andExpect(status().isForbidden());
        delete("/api/notifications/" + creatorNotifId, outsider).andExpect(status().isForbidden());

        // 3. Creator marks notification read -> unreadCount becomes 0
        patch("/api/notifications/" + creatorNotifId + "/read", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));

        get("/api/notifications/unread-count", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        // 4. Creator accepts join request -> Requester receives EVENT_REQUEST_ACCEPTED notification
        patch("/api/events/" + eventId + "/requests/" + requestId + "/accept", creator)
                .andExpect(status().isOk());

        get("/api/notifications/unread-count", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(1));

        get("/api/notifications?type=EVENT_REQUEST_ACCEPTED", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].type").value("EVENT_REQUEST_ACCEPTED"));

        // 5. Buddy request & chat message triggers (service-level) + markAllAsRead + delete
        notificationService.createNotification(new NotificationTriggerEvent(
                requesterId, creatorId, NotificationType.BUDDY_REQUEST,
                "New Buddy Request", "Creator sent you a buddy request",
                NotificationTriggerEvent.toReferenceUuid(9001L), "BUDDY_REQUEST"
        ));
        notificationService.createNotification(new NotificationTriggerEvent(
                requesterId, creatorId, NotificationType.NEW_MESSAGE,
                "New Message", "You have a new message",
                NotificationTriggerEvent.toReferenceUuid(9002L), "MESSAGE"
        ));

        get("/api/notifications/unread-count", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(3));

        patch("/api/notifications/read-all", requester).andExpect(status().isNoContent());

        get("/api/notifications/unread-count", requester)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unreadCount").value(0));

        // Delete one notification
        delete("/api/notifications/" + creatorNotifId, creator).andExpect(status().isNoContent());
        get("/api/notifications", creator)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    private long createUserEvent(String token) throws Exception {
        var start = Event.nowInEventZone().plusDays(10).withNano(0);
        String json = """
                {
                  "title": "Notif Test Event",
                  "description": "Notification integration test event",
                  "category": "MUSIC",
                  "tags": ["music"],
                  "venueName": "Test Arena",
                  "address": "Test Address",
                  "latitude": 28.61,
                  "longitude": 77.20,
                  "startTime": "%s",
                  "endTime": "%s",
                  "budget": 500,
                  "organizerName": "Amigo"
                }
                """.formatted(start, start.plusHours(3));

        String body = post("/api/events", token, json)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long eventId = ((Number) JsonPath.read(body, "$.id")).longValue();
        createdEventIds.add(eventId);
        return eventId;
    }

    private void approve(String adminToken, long eventId) throws Exception {
        long version = ((Number) JsonPath.read(
                get("/api/admin/events/" + eventId, adminToken).andReturn().getResponse().getContentAsString(),
                "$.eventVersion"
        )).longValue();

        post("/api/admin/events/" + eventId + "/approve", adminToken, "{\"eventVersion\": " + version + "}")
                .andExpect(status().isOk());
    }

    private String signup() throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "notiftest-" + unique + "@example.com";

        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Notif", "userName": "notif%s", "email": "%s", "password": "password123"}
                                """.formatted(unique, email)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String token = login(email);
        createdUserIds.add(userId(token));
        return token;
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
