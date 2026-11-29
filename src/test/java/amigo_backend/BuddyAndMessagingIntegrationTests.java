package amigo_backend;

import amigo_backend.repository.UserRepository;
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
class BuddyAndMessagingIntegrationTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (Long userId : createdUserIds) {
            userRepository.findById(userId).ifPresent(userRepository::delete);
        }
        createdUserIds.clear();
    }

    @Test
    void buddyRequestsConnectionsMessagingAndNotificationsEndToEnd() throws Exception {
        String userA = signup("Alice");
        String userB = signup("Bob");
        String outsider = signup("Eve");

        long idA = userId(userA);
        long idB = userId(userB);

        // Self-request -> 400
        post("/api/buddies/requests", userA, "{\"receiverId\": " + idA + "}")
                .andExpect(status().isBadRequest());

        // Unconnected users cannot message -> 403
        post("/api/messages", userA, "{\"recipientId\": " + idB + ", \"messageText\": \"Hi\"}")
                .andExpect(status().isForbidden());

        // A sends buddy request to B -> 201 + BUDDY_REQUEST notification for B
        String req1Body = post("/api/buddies/requests", userA, "{\"receiverId\": " + idB + "}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();
        long req1Id = ((Number) JsonPath.read(req1Body, "$.id")).longValue();

        // Duplicate pending request -> 409
        post("/api/buddies/requests", userA, "{\"receiverId\": " + idB + "}")
                .andExpect(status().isConflict());

        // B sees it in received; A sees it in sent
        get("/api/buddies/requests/received", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(req1Id));

        get("/api/buddies/requests/sent", userA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(req1Id));

        // B received BUDDY_REQUEST notification
        get("/api/notifications?type=BUDDY_REQUEST", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));

        // B cannot cancel A's outgoing request -> 403; A can cancel -> 200
        delete("/api/buddies/requests/" + req1Id, userB).andExpect(status().isForbidden());
        delete("/api/buddies/requests/" + req1Id, userA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        // A sends a new request and B accepts -> Connection + BUDDY_REQUEST_ACCEPTED notification for A
        String req2Body = post("/api/buddies/requests", userA, "{\"receiverId\": " + idB + "}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        long req2Id = ((Number) JsonPath.read(req2Body, "$.id")).longValue();

        patch("/api/buddies/requests/" + req2Id + "/accept", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        get("/api/buddies", userA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(idB));

        get("/api/buddies", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].userId").value(idA));

        get("/api/notifications?type=BUDDY_REQUEST_ACCEPTED", userA)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1));

        // Messaging between connected buddies A and B
        String msgBody = post("/api/messages", userA,
                "{\"personId\": \"" + idB + "\", \"body\": \"Hey Bob, ready for the event?\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.body").value("Hey Bob, ready for the event?"))
                .andExpect(jsonPath("$.isMine").value(true))
                .andReturn().getResponse().getContentAsString();
        long conversationId = ((Number) JsonPath.read(msgBody, "$.conversationId")).longValue();

        // B receives NEW_MESSAGE notification (without private message text exposed)
        get("/api/notifications?type=NEW_MESSAGE", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].message", not(containsString("ready for the event"))));

        // B lists conversations -> unreadCount = 1
        get("/api/messages", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].conversationId").value(conversationId))
                .andExpect(jsonPath("$[0].unreadCount").value(1));

        // Outsider cannot read or send to A-B conversation -> 403
        get("/api/messages/" + conversationId, outsider).andExpect(status().isForbidden());
        post("/api/messages", outsider,
                "{\"conversationId\": " + conversationId + ", \"body\": \"Intruding\"}")
                .andExpect(status().isForbidden());

        // B reads message history -> marks incoming as read
        get("/api/messages/" + idA, userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(1))
                .andExpect(jsonPath("$.messages[0].body").value("Hey Bob, ready for the event?"));

        get("/api/messages", userB)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].unreadCount").value(0));
    }

    private String signup(String firstName) throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "socialtest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "%s", "userName": "soc%s", "email": "%s", "password": "password123"}
                                """.formatted(firstName, unique, email)))
                .andExpect(status().isCreated());

        String token = login(email);
        createdUserIds.add(userId(token));
        return token;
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
        return mockMvc.perform(MockMvcRequestBuilders.post(url)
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
