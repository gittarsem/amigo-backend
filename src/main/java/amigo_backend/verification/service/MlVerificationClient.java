package amigo_backend.verification.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class MlVerificationClient {

    private final RestClient restClient;

    public MlVerificationClient(
            @Value("${ml.service.base-url:}") String baseUrl,
            @Value("${ml.service.token:}") String token,
            @Value("${ml.service.verification-timeout:30s}") Duration timeout
    ) {
        if (baseUrl == null || baseUrl.isBlank()) {
            this.restClient = null;
            return;
        }

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(timeout).build()
        );
        requestFactory.setReadTimeout(timeout);

        RestClient.Builder builder = RestClient.builder()
                .baseUrl(baseUrl.trim())
                .requestFactory(new BufferingClientHttpRequestFactory(requestFactory));

        if (token != null && !token.isBlank()) {
            builder.defaultHeader("X-Service-Token", token.trim());
        }

        this.restClient = builder.build();
    }

    public MlChallengeResponse generateChallenge() {
        requireConfigured();
        try {
            MlChallengeResponse response = restClient.post()
                    .uri("/v1/verify/challenge")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of())
                    .retrieve()
                    .body(MlChallengeResponse.class);

            if (response == null || response.challengeId() == null || response.challengeId().isBlank()) {
                throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_EMPTY_RESPONSE",
                        "Verification service returned an invalid challenge", true);
            }
            return response;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw mapAccessError(ex);
        } catch (RestClientException ex) {
            throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                    "Verification service is temporarily unavailable", true);
        }
    }

    public MlLivenessResponse verifyLiveness(
            String challengeId,
            MultipartFile video,
            List<MultipartFile> profilePhotos,
            Long userIdForDuplicateCheck
    ) {
        requireConfigured();

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("challenge_id", challengeId);
        body.add("video", toFileResource(video, "video.mp4"));
        for (MultipartFile photo : profilePhotos) {
            body.add("profile_photos", toFileResource(photo, "photo.jpg"));
        }
        if (userIdForDuplicateCheck != null) {
            body.add("user_id", String.valueOf(userIdForDuplicateCheck));
        }

        try {
            MlLivenessResponse response = restClient.post()
                    .uri("/v1/verify/liveness")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(MlLivenessResponse.class);

            if (response == null || response.decision() == null || response.decision().isBlank()) {
                throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_EMPTY_RESPONSE",
                        "Verification service returned an empty decision", true);
            }
            return response;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw mapAccessError(ex);
        } catch (RestClientException ex) {
            throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                    "Verification service is temporarily unavailable", true);
        }
    }

    public MlFaceResponse verifyFace(MultipartFile selfie, List<MultipartFile> profilePhotos) {
        requireConfigured();

        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("selfie", toFileResource(selfie, "selfie.jpg"));
        for (MultipartFile photo : profilePhotos) {
            body.add("profile_photos", toFileResource(photo, "photo.jpg"));
        }

        try {
            MlFaceResponse response = restClient.post()
                    .uri("/v1/verify/face")
                    .contentType(MediaType.MULTIPART_FORM_DATA)
                    .body(body)
                    .retrieve()
                    .body(MlFaceResponse.class);

            if (response == null || response.decision() == null || response.decision().isBlank()) {
                throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_EMPTY_RESPONSE",
                        "Verification service returned an empty decision", true);
            }
            return response;
        } catch (RestClientResponseException ex) {
            throw mapHttpError(ex);
        } catch (ResourceAccessException ex) {
            throw mapAccessError(ex);
        } catch (RestClientException ex) {
            throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                    "Verification service is temporarily unavailable", true);
        }
    }

    public void deleteFaceTemplate(Long userId) {
        if (restClient == null || userId == null) {
            return;
        }
        try {
            restClient.delete()
                    .uri("/v1/verify/users/{userId}/face", userId)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RuntimeException ex) {
            log.warn("Failed to delete ML face template for userId={}: {}", userId, ex.getMessage());
        }
    }

    private void requireConfigured() {
        if (restClient == null) {
            throw new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_NOT_CONFIGURED",
                    "Verification service is not configured", true);
        }
    }

    private static ByteArrayResource toFileResource(MultipartFile file, String fallbackName) {
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new MlVerificationException(HttpStatus.BAD_REQUEST, "INVALID_MEDIA",
                    "Failed to read uploaded media file", false);
        }
        String filename = file.getOriginalFilename() == null || file.getOriginalFilename().isBlank()
                ? fallbackName
                : file.getOriginalFilename();
        return new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return filename;
            }
        };
    }

    private static MlVerificationException mapHttpError(RestClientResponseException ex) {
        int code = ex.getStatusCode().value();
        if (code == 400) {
            return new MlVerificationException(HttpStatus.BAD_REQUEST, "INVALID_MEDIA",
                    "Uploaded media or challenge is invalid", true);
        }
        if (code == 401 || code == 403) {
            return new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_AUTH_FAILED",
                    "Verification service authentication failed", true);
        }
        if (code == 411) {
            return new MlVerificationException(HttpStatus.BAD_GATEWAY, "ML_LENGTH_REQUIRED",
                    "Verification service rejected request without Content-Length", true);
        }
        if (code == 413) {
            return new MlVerificationException(HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE",
                    "Uploaded media exceeds maximum allowed size", false);
        }
        if (code == 422) {
            return new MlVerificationException(HttpStatus.UNPROCESSABLE_ENTITY, "INVALID_MEDIA",
                    "Uploaded media could not be processed", true);
        }
        if (code == 429) {
            return new MlVerificationException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMIT_EXCEEDED",
                    "Too many verification requests. Please try again later", true);
        }
        return new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, "ML_SERVICE_UNAVAILABLE",
                "Verification service is temporarily unavailable", true);
    }

    private static MlVerificationException mapAccessError(ResourceAccessException ex) {
        String code = ex.getCause() instanceof HttpTimeoutException ? "ML_TIMEOUT" : "ML_SERVICE_UNAVAILABLE";
        return new MlVerificationException(HttpStatus.SERVICE_UNAVAILABLE, code,
                "Verification service is temporarily unavailable", true);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MlChallengeResponse(
            @JsonProperty("challenge_id") String challengeId,
            @JsonProperty("expires_in_s") Long expiresInSeconds,
            List<ChallengeStep> steps,
            Object instructions,
            @JsonProperty("expires_at") String expiresAt
    ) {
        public MlChallengeResponse(String challengeId, List<String> instructions, String expiresAt) {
            this(challengeId, null, null, instructions, expiresAt);
        }

        public List<String> resolvedInstructions() {
            if (steps != null && !steps.isEmpty()) {
                return steps.stream()
                        .map(s -> s.prompt() != null && !s.prompt().isBlank() ? s.prompt() : s.action())
                        .filter(s -> s != null && !s.isBlank())
                        .toList();
            }
            if (instructions instanceof List<?> list) {
                return list.stream().map(String::valueOf).toList();
            }
            if (instructions instanceof String text && !text.isBlank()) {
                return List.of(text);
            }
            return List.of();
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record ChallengeStep(String action, String prompt) {
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MlFaceResponse(
            String decision,
            @JsonProperty("confidence_score") Double confidenceScore,
            @JsonProperty("model_version") String modelVersion,
            String reason
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MlLivenessResponse(
            String decision,
            LivenessResult liveness,
            @JsonProperty("same_person_throughout") Boolean samePersonThroughout,
            @JsonProperty("duplicate_check") DuplicateCheck duplicateCheck,
            @JsonProperty("model_version") String modelVersion,
            String reason
    ) {
        @JsonIgnoreProperties(ignoreUnknown = true)
        public record LivenessResult(Boolean passed) {
        }

        @JsonIgnoreProperties(ignoreUnknown = true)
        public record DuplicateCheck(@JsonProperty("duplicate_found") Boolean duplicateFound) {
        }
    }

    @Getter
    public static class MlVerificationException extends RuntimeException {
        private final HttpStatus status;
        private final String errorCode;
        private final boolean retryAllowed;

        public MlVerificationException(HttpStatus status, String errorCode, String message, boolean retryAllowed) {
            super(message);
            this.status = status;
            this.errorCode = errorCode;
            this.retryAllowed = retryAllowed;
        }
    }
}
