package amigo_backend;

import amigo_backend.entity.User;
import amigo_backend.entity.UserProfile;
import amigo_backend.enums.Role;
import amigo_backend.repository.UserProfileRepository;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UserDiscoveryIntegrationTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private UserProfileRepository userProfileRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void unauthenticatedAccessReturnsPaginatedDefaultSizeSixWithoutSensitiveFields() throws Exception {
        String marker = "disc" + System.nanoTime();
        for (int i = 0; i < 8; i++) {
            createUser(marker + "_" + i, "User" + i, "Chandigarh", true, User.UserStatus.ACTIVE, Role.USER, null, null);
        }
        entityManager.flush();

        // Page 0 with default size (6) and search filter matching our 8 test users
        String page0Body = mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .param("search", marker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(6))
                .andExpect(jsonPath("$.totalElements").value(8))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true))
                .andExpect(jsonPath("$.users.length()").value(6))
                .andExpect(jsonPath("$.users[0].userId").exists())
                .andExpect(jsonPath("$.users[0].name").exists())
                .andExpect(jsonPath("$.users[0].username").exists())
                .andExpect(jsonPath("$.users[0].city").value("Chandigarh"))
                .andExpect(jsonPath("$.users[0].interests").isArray())
                .andReturn().getResponse().getContentAsString();

        // Sensitive fields must NEVER appear
        assertThat(page0Body).doesNotContain("\"email\"");
        assertThat(page0Body).doesNotContain("\"password\"");
        assertThat(page0Body).doesNotContain("\"phone\"");
        assertThat(page0Body).doesNotContain("\"verificationStatus\"");
        assertThat(page0Body).doesNotContain("\"faceVerified\"");
        assertThat(page0Body).doesNotContain("\"accessToken\"");

        // Page 1 returns remaining 2 users
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .param("search", marker)
                        .param("page", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.users.length()").value(2))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void excludesDeletedSuspendedPrivateAdminAndCurrentAuthenticatedUser() throws Exception {
        String marker = "priv" + System.nanoTime();
        User active = createUser(marker + "_active", "Active", "Delhi", true, User.UserStatus.ACTIVE, Role.USER, null, null);
        User deleted = createUser(marker + "_del", "Deleted", "Delhi", true, User.UserStatus.DELETED, Role.USER, null, null);
        User suspended = createUser(marker + "_susp", "Suspended", "Delhi", true, User.UserStatus.SUSPENDED, Role.USER, null, null);
        User priv = createUser(marker + "_priv", "Private", "Delhi", false, User.UserStatus.ACTIVE, Role.USER, null, null);
        User admin = createUser(marker + "_admin", "Admin", "Delhi", true, User.UserStatus.ACTIVE, Role.ADMIN, null, null);

        String selfToken = signup(marker + "_self");
        String selfUsername = JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                                .header("Authorization", "Bearer " + selfToken))
                        .andReturn().getResponse().getContentAsString(),
                "$.username"
        );
        entityManager.flush();

        // Unauthenticated: sees active + self, excludes deleted, suspended, private, admin
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .param("search", marker)
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[*].username", hasItem(active.getUserName())))
                .andExpect(jsonPath("$.users[*].username", not(hasItem(deleted.getUserName()))))
                .andExpect(jsonPath("$.users[*].username", not(hasItem(suspended.getUserName()))))
                .andExpect(jsonPath("$.users[*].username", not(hasItem(priv.getUserName()))))
                .andExpect(jsonPath("$.users[*].username", not(hasItem(admin.getUserName()))));

        // Authenticated: also excludes current user
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .header("Authorization", "Bearer " + selfToken)
                        .param("search", marker)
                        .param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users[*].username", hasItem(active.getUserName())))
                .andExpect(jsonPath("$.users[*].username", not(hasItem(selfUsername))));
    }

    @Test
    void prioritizesNearbyUsersAndSupportsCityFilter() throws Exception {
        String marker = "geo" + System.nanoTime();
        // Reference point: Chandigarh (30.7333, 76.7794)
        User farUser = createUser(marker + "_far", "Far", "Mumbai", true, User.UserStatus.ACTIVE, Role.USER,
                new BigDecimal("19.0760"), new BigDecimal("72.8777"));
        User nearUser = createUser(marker + "_near", "Near", "Chandigarh", true, User.UserStatus.ACTIVE, Role.USER,
                new BigDecimal("30.7400"), new BigDecimal("76.7800"));
        User noLocUser = createUser(marker + "_noloc", "NoLoc", "Chandigarh", true, User.UserStatus.ACTIVE, Role.USER,
                null, null);
        entityManager.flush();

        String response = mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .param("search", marker)
                        .param("lat", "30.7333")
                        .param("lng", "76.7794"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.users.length()").value(3))
                .andExpect(jsonPath("$.users[0].username").value(nearUser.getUserName()))
                .andExpect(jsonPath("$.users[1].username").value(farUser.getUserName()))
                .andExpect(jsonPath("$.users[2].username").value(noLocUser.getUserName()))
                .andReturn().getResponse().getContentAsString();

        List<Double> distances = JsonPath.read(response, "$.users[*].distance");
        assertThat(distances.get(0)).isLessThan(5.0);
        assertThat(distances.get(1)).isGreaterThan(1000.0);
        assertThat(distances.get(2)).isNull();

        // City filter
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/discover")
                        .param("search", marker)
                        .param("city", "Mumbai"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.users[0].username").value(farUser.getUserName()));
    }

    private User createUser(
            String username,
            String firstName,
            String city,
            boolean isPublic,
            User.UserStatus status,
            Role role,
            BigDecimal lat,
            BigDecimal lng
    ) {
        User user = userRepository.save(User.builder()
                .email(username + "@example.com")
                .userName(username)
                .password("encoded-pass")
                .firstName(firstName)
                .lastName("Tester")
                .role(role)
                .status(status)
                .latitude(lat)
                .longitude(lng)
                .build());

        userProfileRepository.save(UserProfile.builder()
                .user(user)
                .city(city)
                .profileImageUrl("https://example.com/" + username + ".jpg")
                .isPublic(isPublic)
                .build());
        return user;
    }

    private String signup(String username) throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String email = username + "-" + n + "@example.com";
        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Self", "userName": "%s", "email": "%s", "password": "password123"}
                                """.formatted(username, email)))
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
}
