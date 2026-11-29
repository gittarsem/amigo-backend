package amigo_backend;

import amigo_backend.entity.Event;
import amigo_backend.enums.Role;
import amigo_backend.repository.UserRepository;
import amigo_backend.service.CloudinaryStorageService;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MyEventsAndTravelMemoriesTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @MockitoBean
    private CloudinaryStorageService cloudinaryStorageService;

    @Test
    void goingEventsAppearInMyEventsAndPublicUserEventsAndStats() throws Exception {
        String admin = signupAdmin();
        String user = signup("Attendee");
        String host = signup("Host");
        String userUsername = username(user);

        // Admin publishes an event -> APPROVED
        long adminEventId = createEvent(admin, "Admin Concert");

        // Host creates a USER event -> PENDING_REVIEW, then approved
        long hostedEventId = createEvent(host, "Host Meetup");
        approve(admin, hostedEventId);

        // User joins admin event (GOING) and sends pending request to host event (PENDING)
        mockMvc.perform(MockMvcRequestBuilders.post("/api/events/" + adminEventId + "/join")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk());

        mockMvc.perform(MockMvcRequestBuilders.post("/api/events/" + hostedEventId + "/requests")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isCreated());

        // /api/users/me/events and /api/my-events include GOING event, exclude PENDING request
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/me/events")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) adminEventId)))
                .andExpect(jsonPath("$[*].id", not(hasItem((int) hostedEventId))))
                .andExpect(jsonPath("$[?(@.id == " + adminEventId + ")].participationStatus", hasItem("GOING")));

        mockMvc.perform(MockMvcRequestBuilders.get("/api/my-events")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem((int) adminEventId)));

        // Public /api/users/{username}/events reflects GOING immediately in upcomingEvents
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.upcomingEvents[*].id", hasItem((int) adminEventId)))
                .andExpect(jsonPath("$.upcomingEvents[*].id", not(hasItem((int) hostedEventId))));

        // Profile stats reflect eventsAttendedCount = 1
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventsAttendedCount").value(1));
    }

    @Test
    void travelMemoriesUploadPublicGalleryEditDeleteAndStatsWork() throws Exception {
        when(cloudinaryStorageService.uploadImage(any(), anyString(), anyString()))
                .thenReturn(new CloudinaryStorageService.UploadResult(
                        "https://res.cloudinary.com/demo/image/upload/v1/buddysync/memories/m1.jpg",
                        "buddysync/memories/m1"
                ));

        String owner = signup("Traveler");
        String other = signup("Stranger");
        String ownerUsername = username(owner);

        // Unauthenticated upload is rejected
        MockMultipartFile file = new MockMultipartFile(
                "file", "trip.jpg", "image/jpeg", "fake-image-bytes".getBytes());

        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/memories").file(file))
                .andExpect(status().isForbidden());

        // Upload public memory
        String publicBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/memories")
                        .file(file)
                        .param("caption", "Sunset in Goa")
                        .param("location", "Goa")
                        .param("eventName", "Beach Fest")
                        .param("eventDate", "2026-10-15")
                        .param("isPublic", "true")
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.imageUrl").value("https://res.cloudinary.com/demo/image/upload/v1/buddysync/memories/m1.jpg"))
                .andExpect(jsonPath("$.caption").value("Sunset in Goa"))
                .andReturn().getResponse().getContentAsString();
        String publicId = JsonPath.read(publicBody, "$.id");

        // Upload private memory
        String privateBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/memories")
                        .file(file)
                        .param("caption", "Private note")
                        .param("isPublic", "false")
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String privateId = JsonPath.read(privateBody, "$.id");

        // Owner sees both in /api/users/me/memories
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/me/memories")
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // Public gallery returns only public memory (works without JWT)
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + ownerUsername + "/memories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(publicId));

        // Profile stats show memoriesCount = 1 (public memories)
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + ownerUsername + "/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memoriesCount").value(1));

        // Another user cannot edit or delete -> 403
        mockMvc.perform(MockMvcRequestBuilders.put("/api/memories/" + publicId)
                        .header("Authorization", "Bearer " + other)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\": \"Hacked\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(MockMvcRequestBuilders.delete("/api/memories/" + publicId)
                        .header("Authorization", "Bearer " + other))
                .andExpect(status().isForbidden());

        // Owner updates caption
        mockMvc.perform(MockMvcRequestBuilders.put("/api/memories/" + publicId)
                        .header("Authorization", "Bearer " + owner)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"caption\": \"Golden Hour in Goa\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.caption").value("Golden Hour in Goa"));

        // Owner deletes public memory -> 204, Cloudinary cleanup called, memoriesCount = 0
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/memories/" + publicId)
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isNoContent());

        verify(cloudinaryStorageService).deleteImage("buddysync/memories/m1");

        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + ownerUsername + "/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.memoriesCount").value(0));

        // Clean up private memory
        mockMvc.perform(MockMvcRequestBuilders.delete("/api/memories/" + privateId)
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isNoContent());
    }

    @Test
    void event21ParticipationAndUnifiedProfileFeedWork() throws Exception {
        when(cloudinaryStorageService.uploadImage(any(), anyString(), anyString()))
                .thenReturn(new CloudinaryStorageService.UploadResult(
                        "https://res.cloudinary.com/demo/image/upload/v1/buddysync/memories/feed1.jpg",
                        "buddysync/memories/feed1"
                ));

        // Verify existing DB event 21 and user 'syush'
        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/21/participants"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eventId").value(21))
                .andExpect(jsonPath("$.participantCount", greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.participants[*].userName", hasItem("syush")));

        String user = signup("FeedUser");
        String admin = signupAdmin();
        String userUsername = username(user);

        // User joins event 21 -> event details report GOING, duplicate join -> 409
        mockMvc.perform(MockMvcRequestBuilders.post("/api/events/21/join")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk());

        mockMvc.perform(MockMvcRequestBuilders.get("/api/events/21")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participationStatus").value("GOING"))
                .andExpect(jsonPath("$.isParticipating").value(true));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/events/21/join")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isConflict());

        // Host an approved event and a pending event + upload a public memory
        long approvedHostedId = createEvent(user, "Hosted Approved Event");
        approve(admin, approvedHostedId);
        long pendingHostedId = createEvent(user, "Hosted Pending Event");

        MockMultipartFile file = new MockMultipartFile(
                "file", "feed.jpg", "image/jpeg", "feed-image".getBytes());
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/memories")
                        .file(file)
                        .param("caption", "Feed Memory")
                        .param("location", "Manali")
                        .header("Authorization", "Bearer " + user))
                .andExpect(status().isCreated());

        // Unified public feed (no JWT) contains TRAVEL_MEMORY and approved HOSTED_EVENT, excludes pending
        mockMvc.perform(MockMvcRequestBuilders.get("/api/users/" + userUsername + "/feed?page=0&size=20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].type", hasItems("TRAVEL_MEMORY", "HOSTED_EVENT")))
                .andExpect(jsonPath("$.items[*].title", hasItem("Hosted Approved Event")))
                .andExpect(jsonPath("$.items[*].title", not(hasItem("Hosted Pending Event"))))
                .andExpect(jsonPath("$.hasNext").value(false));
    }

    private long createEvent(String token, String title) throws Exception {
        var start = Event.nowInEventZone().plusDays(10).withNano(0);
        String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/events")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "title": "%s",
                                  "description": "Memory & events test",
                                  "category": "MUSIC",
                                  "tags": ["music"],
                                  "venueName": "Arena",
                                  "address": "Goa",
                                  "latitude": 15.29,
                                  "longitude": 74.12,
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
        String email = "memtest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "%s", "userName": "mem%s", "email": "%s", "password": "password123"}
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

    private String username(String token) throws Exception {
        return JsonPath.read(
                mockMvc.perform(MockMvcRequestBuilders.get("/api/auth/me")
                                .header("Authorization", "Bearer " + token))
                        .andReturn().getResponse().getContentAsString(),
                "$.username"
        );
    }
}
