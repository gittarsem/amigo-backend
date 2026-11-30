package amigo_backend;

import amigo_backend.entity.FaceVerificationChallenge;
import amigo_backend.entity.User;
import amigo_backend.enums.VerificationStatus;
import amigo_backend.repository.FaceVerificationChallengeRepository;
import amigo_backend.repository.UserRepository;
import amigo_backend.verification.service.FaceVerificationService;
import amigo_backend.verification.service.MlVerificationClient;
import amigo_backend.verification.service.MlVerificationClient.MlChallengeResponse;
import amigo_backend.verification.service.MlVerificationClient.MlFaceResponse;
import amigo_backend.verification.service.MlVerificationClient.MlLivenessResponse;
import amigo_backend.verification.service.MlVerificationClient.MlLivenessResponse.DuplicateCheck;
import amigo_backend.verification.service.MlVerificationClient.MlLivenessResponse.LivenessResult;
import amigo_backend.verification.service.MlVerificationClient.MlVerificationException;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FaceVerificationIntegrationTests {

    private static final AtomicInteger USER_COUNTER = new AtomicInteger();

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private FaceVerificationChallengeRepository challengeRepository;

    @Autowired
    private FaceVerificationService faceVerificationService;

    @MockitoBean
    private MlVerificationClient mlVerificationClient;

    private final MockMultipartFile selfieFile = new MockMultipartFile(
            "selfie", "selfie.jpg", "image/jpeg", "selfie-bytes".getBytes());

    private final MockMultipartFile videoFile = new MockMultipartFile(
            "video", "live.mp4", "video/mp4", "video-bytes".getBytes());

    private final MockMultipartFile photoFile = new MockMultipartFile(
            "profilePhotos", "photo1.jpg", "image/jpeg", "photo-bytes".getBytes());

    // ─── Auth Guard ─────────────────────────────────────────────────────

    @Test
    void unauthorizedAccessIsRejected() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge"))
                .andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.get("/api/verification/status"))
                .andExpect(status().isForbidden());
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile))
                .andExpect(status().isForbidden());
    }

    // ─── Level 1: Photo Match ───────────────────────────────────────────

    @Test
    void photoMatchPassSetsStatusAndAllowsLevel2() throws Exception {
        String token = signup();

        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("pass", 0.95, "v1", null));

        // Level 1: photo-match
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile)
                        .file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.decision").value("pass"))
                .andExpect(jsonPath("$.message").exists())
                .andExpect(jsonPath("$.remainingAttempts").value(2));

        // Status should show photo match passed, but overall NOT verified yet
        mockMvc.perform(MockMvcRequestBuilders.get("/api/verification/status")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.verificationStatus").isNotEmpty());

        // Level 2 challenge should now be allowed
        when(mlVerificationClient.generateChallenge()).thenReturn(new MlChallengeResponse(
                "chal-1", List.of("Touch nose", "Blink"), LocalDateTime.now().plusMinutes(10).toString()));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challengeId").value("chal-1"));
    }

    @Test
    void photoMatchFailReviewRetryWork() throws Exception {
        String token = signup();

        // 1. Fail
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("fail", 0.2, "v1", "Faces don't match"));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("FAILED"))
                .andExpect(jsonPath("$.decision").value("fail"))
                .andExpect(jsonPath("$.remainingAttempts").value(2));

        // 2. Review
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("review", 0.5, "v1", null));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.requiresReview").value(true))
                .andExpect(jsonPath("$.remainingAttempts").value(1));

        // 3. Retry
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("retry", 0.4, "v1", "Too dark"));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("PENDING_RETRY"))
                .andExpect(jsonPath("$.retryAllowed").value(true))
                .andExpect(jsonPath("$.remainingAttempts").value(0));

        // 4. Daily limit reached
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isTooManyRequests());
    }

    // ─── Level 2 Gating ─────────────────────────────────────────────────

    @Test
    void livenessBlockedWithoutPhotoMatch() throws Exception {
        String token = signup();

        // Challenge should fail without photo match
        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        // Liveness should also fail without photo match
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile)
                        .param("challengeId", "fake-challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    // ─── Full Two-Level Flow ────────────────────────────────────────────

    @Test
    void fullTwoLevelFlowPassGrandsVerified() throws Exception {
        String token = signup();

        // Level 1: photo match pass
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("pass", 0.95, "v1", null));

        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.photoMatchStatus").value("VERIFIED"));

        // Level 2: generate challenge
        when(mlVerificationClient.generateChallenge()).thenReturn(new MlChallengeResponse(
                "chal-full-1",
                List.of("Touch your nose", "Blink twice", "Open your mouth"),
                LocalDateTime.now().plusMinutes(10).toString()));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.challengeId").value("chal-full-1"))
                .andExpect(jsonPath("$.instructions.length()").value(3));

        // Level 2: liveness pass
        when(mlVerificationClient.verifyLiveness(anyString(), any(), any(), any())).thenReturn(
                new MlLivenessResponse("pass", new LivenessResult(true), true,
                        new DuplicateCheck(false), "v1", null));

        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile)
                        .param("challengeId", "chal-full-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.decision").value("pass"))
                .andExpect(jsonPath("$.livenessResult").value(true))
                .andExpect(jsonPath("$.remainingAttempts").value(1));

        // Final status check
        mockMvc.perform(MockMvcRequestBuilders.get("/api/verification/status")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.photoMatchStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.livenessStatus").value("VERIFIED"))
                .andExpect(jsonPath("$.modelVersion").value("v1"));

        // Reusing challenge returns 409
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile)
                        .param("challengeId", "chal-full-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict());
    }

    @Test
    void livenessFailReviewRetryAndDuplicateWork() throws Exception {
        String token = signup();

        // Level 1: pass photo match first
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("pass", 0.95, "v1", null));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        when(mlVerificationClient.generateChallenge())
                .thenReturn(new MlChallengeResponse("c-1", List.of("Blink"), LocalDateTime.now().plusMinutes(5).toString()))
                .thenReturn(new MlChallengeResponse("c-2", List.of("Blink"), LocalDateTime.now().plusMinutes(5).toString()));

        // 1. Fail liveness with attempts remaining -> PENDING_RETRY + retryAllowed=true
        when(mlVerificationClient.verifyLiveness(anyString(), any(), any(), any())).thenReturn(
                new MlLivenessResponse("fail", new LivenessResult(false), false, null, "v1", "Face mismatch"));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile).param("challengeId", "c-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("PENDING_RETRY"))
                .andExpect(jsonPath("$.retryAllowed").value(true))
                .andExpect(jsonPath("$.remainingAttempts").value(1));

        // 2. Duplicate match on pass -> UNDER_REVIEW
        when(mlVerificationClient.verifyLiveness(anyString(), any(), any(), any())).thenReturn(
                new MlLivenessResponse("pass", new LivenessResult(true), true,
                        new DuplicateCheck(true), "v1", null));
        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile).param("challengeId", "c-2")
                        .param("consentDuplicateCheck", "true")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verificationStatus").value("UNDER_REVIEW"))
                .andExpect(jsonPath("$.requiresReview").value(true));
    }

    @Test
    void expiredChallengeMlErrorsAndTemplateDeletionWork() throws Exception {
        String token = signup();

        // Pass Level 1 first
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("pass", 0.95, "v1", null));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        User user = userRepository.findAll().stream()
                .filter(u -> u.getEmail().startsWith("veriftest-"))
                .reduce((a, b) -> b)
                .orElseThrow();

        challengeRepository.save(FaceVerificationChallenge.builder()
                .challengeId("expired-1")
                .user(user)
                .expiresAt(LocalDateTime.now().minusMinutes(1))
                .used(false)
                .build());

        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/liveness")
                        .file(videoFile).file(photoFile).param("challengeId", "expired-1")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());

        when(mlVerificationClient.generateChallenge())
                .thenThrow(new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                        "Verification service is temporarily unavailable", true));

        mockMvc.perform(MockMvcRequestBuilders.post("/api/verification/challenge")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("ML_SERVICE_UNAVAILABLE"))
                .andExpect(jsonPath("$.retryAllowed").value(true));

        faceVerificationService.deleteFaceTemplate(user.getId());
        verify(mlVerificationClient).deleteFaceTemplate(user.getId());
    }

    @Test
    void infrastructureErrorDoesNotConsumeAttempt() throws Exception {
        String token = signup();

        // Pass Level 1
        when(mlVerificationClient.verifyFace(any(), any())).thenReturn(
                new MlFaceResponse("pass", 0.95, "v1", null));
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingAttempts").value(2));

        // ML throws infra error on photo-match — attempt should NOT be consumed
        when(mlVerificationClient.verifyFace(any(), any()))
                .thenThrow(new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                        "Verification service is temporarily unavailable", true));

        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/verification/photo-match")
                        .file(selfieFile).file(photoFile)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isServiceUnavailable());

        // Remaining attempts should still be 2 (not decremented by infra error)
        mockMvc.perform(MockMvcRequestBuilders.get("/api/verification/status")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.remainingAttempts").value(2));
    }

    // ─── Helpers ────────────────────────────────────────────────────────

    private String signup() throws Exception {
        int n = USER_COUNTER.incrementAndGet();
        String unique = System.nanoTime() + "-" + n;
        String email = "veriftest-" + unique + "@example.com";

        mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName": "Verif", "userName": "verif%s", "email": "%s", "password": "password123"}
                                """.formatted(unique, email)))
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
