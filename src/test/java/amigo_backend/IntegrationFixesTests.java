package amigo_backend;

import amigo_backend.enums.Role;
import amigo_backend.repository.UserRepository;
import com.jayway.jsonpath.JsonPath;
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
class IntegrationFixesTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Test
    void eventDiscoveryCreatedByMeAdminPendingInterestsPeopleAndClansAllWork() throws Exception {
        String userToken = signup();
        String adminToken = signupAdmin();

        // 1. Event discovery (public)
        get("/api/events", null).andExpect(status().isOk());

        // 2. Created By Me (/api/events/created-by-me and /api/users/me/events)
        get("/api/events/created-by-me", userToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)));

        get("/api/users/me/events", userToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)));

        // 3. Admin pending event listing (must handle normalized categories and null createdBy/verification)
        get("/api/admin/events/pending", adminToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)));

        // 4. Interest retrieval
        get("/api/interests", userToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.interests", isA(java.util.List.class)));

        // 5. People and Clans endpoints
        get("/api/people", userToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", isA(java.util.List.class)));

        get("/api/clans", userToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()", greaterThanOrEqualTo(4)))
                .andExpect(jsonPath("$[*].name", hasItem("Music Lovers")));
    }

    private String signup() throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "fixtest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Test", "userName": "fix%s", "email": "%s", "password": "password123"}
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

    private ResultActions get(String url, String token) throws Exception {
        var req = MockMvcRequestBuilders.get(url);
        if (token != null) {
            req.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(req);
    }
}
