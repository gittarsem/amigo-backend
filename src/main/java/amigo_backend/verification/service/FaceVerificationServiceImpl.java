package amigo_backend.verification.service;

import amigo_backend.common.exception.ApiException;
import amigo_backend.dto.verification.ChallengeResponseDTO;
import amigo_backend.dto.verification.LivenessVerificationResponseDTO;
import amigo_backend.dto.verification.PhotoMatchResponseDTO;
import amigo_backend.dto.verification.VerificationStatusResponseDTO;
import amigo_backend.entity.FaceVerificationChallenge;
import amigo_backend.entity.User;
import amigo_backend.enums.VerificationStatus;
import amigo_backend.repository.FaceVerificationChallengeRepository;
import amigo_backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class FaceVerificationServiceImpl implements FaceVerificationService {

    private static final int MAX_ATTEMPTS_PER_DAY = 3;
    private static final long MAX_VIDEO_BYTES = 40L * 1024 * 1024;
    private static final long MAX_PHOTO_BYTES = 8L * 1024 * 1024;
    private static final long MAX_SELFIE_BYTES = 8L * 1024 * 1024;
    private static final int MAX_PHOTOS = 5;
    private static final Set<String> ALLOWED_VIDEO_TYPES = Set.of("video/mp4", "video/webm");

    private final UserRepository userRepository;
    private final FaceVerificationChallengeRepository challengeRepository;
    private final MlVerificationClient mlVerificationClient;

    // ─── Level 1: Photo Match ───────────────────────────────────────────

    @Override
    @Transactional
    public PhotoMatchResponseDTO verifyPhotoMatch(
            String email,
            MultipartFile selfie,
            List<MultipartFile> profilePhotos
    ) {
        User user = findUserByEmail(email);

        validateSelfie(selfie);
        validatePhotos(profilePhotos);

        int remainingBefore = remainingAttemptsToday(user);
        if (remainingBefore <= 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Daily verification attempt limit (3) reached. Try again tomorrow");
        }

        // Call ML service FIRST — before consuming the attempt
        MlVerificationClient.MlFaceResponse mlResponse =
                mlVerificationClient.verifyFace(selfie, profilePhotos);

        // ML call succeeded — NOW consume the attempt
        incrementAttempt(user);

        String decision = mlResponse.decision().trim().toLowerCase(Locale.ROOT);

        VerificationStatus photoStatus;
        boolean success;
        boolean requiresReview = false;
        boolean retryAllowed = false;
        String message;

        switch (decision) {
            case "pass" -> {
                photoStatus = VerificationStatus.VERIFIED;
                success = true;
                message = "Photo match successful. Proceed to liveness verification.";
            }
            case "review" -> {
                photoStatus = VerificationStatus.UNDER_REVIEW;
                success = true;
                requiresReview = true;
                message = "Photo match is under review";
            }
            case "retry" -> {
                photoStatus = VerificationStatus.PENDING_RETRY;
                success = false;
                retryAllowed = true;
                message = mlResponse.reason() != null && !mlResponse.reason().isBlank()
                        ? mlResponse.reason()
                        : "Please retry with a clearer selfie";
            }
            default -> { // "fail" or unknown
                photoStatus = VerificationStatus.FAILED;
                success = false;
                retryAllowed = remainingAttemptsToday(user) > 0;
                message = mlResponse.reason() != null && !mlResponse.reason().isBlank()
                        ? mlResponse.reason()
                        : "Photo match unsuccessful";
            }
        }

        user.setPhotoMatchStatus(photoStatus);
        // Do NOT update overall verificationStatus or grant badge at Level 1
        if (mlResponse.modelVersion() != null && !mlResponse.modelVersion().isBlank()) {
            user.setVerificationModelVersion(mlResponse.modelVersion());
        }
        userRepository.save(user);

        return new PhotoMatchResponseDTO(
                success,
                photoStatus,
                user.getVerificationStatus(),
                decision,
                message,
                requiresReview,
                retryAllowed,
                remainingAttemptsToday(user),
                user.getVerificationModelVersion()
        );
    }

    // ─── Level 2: Liveness (requires Level 1 pass) ─────────────────────

    @Override
    @Transactional
    public ChallengeResponseDTO generateChallenge(String email) {
        User user = findUserByEmail(email);

        // Gate: Level 1 must be passed
        if (user.getPhotoMatchStatus() != VerificationStatus.VERIFIED) {
            throw ApiException.badRequest(
                    "Photo match (Level 1) must be completed before liveness verification");
        }

        int remaining = remainingAttemptsToday(user);
        if (remaining <= 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Daily verification attempt limit (3) reached. Try again tomorrow");
        }

        MlVerificationClient.MlChallengeResponse mlResponse = mlVerificationClient.generateChallenge();
        LocalDateTime expiresAt = mlResponse.expiresInSeconds() != null && mlResponse.expiresInSeconds() > 0
                ? LocalDateTime.now().plusSeconds(mlResponse.expiresInSeconds())
                : parseExpiresAt(mlResponse.expiresAt());

        FaceVerificationChallenge challenge = FaceVerificationChallenge.builder()
                .challengeId(mlResponse.challengeId())
                .user(user)
                .expiresAt(expiresAt)
                .used(false)
                .build();
        challengeRepository.save(challenge);

        if (user.getVerificationStatus() == VerificationStatus.NOT_STARTED
                || user.getVerificationStatus() == VerificationStatus.FAILED
                || user.getVerificationStatus() == VerificationStatus.PENDING_RETRY) {
            user.setVerificationStatus(VerificationStatus.PENDING);
            user.setLivenessStatus(VerificationStatus.PENDING);
            userRepository.save(user);
        }

        return new ChallengeResponseDTO(
                true,
                user.getVerificationStatus(),
                mlResponse.challengeId(),
                mlResponse.resolvedInstructions(),
                expiresAt
        );
    }

    @Override
    @Transactional
    public LivenessVerificationResponseDTO verifyLiveness(
            String email,
            String challengeId,
            MultipartFile video,
            List<MultipartFile> profilePhotos,
            boolean consentDuplicateCheck
    ) {
        User user = findUserByEmail(email);

        // Gate: Level 1 must be passed
        if (user.getPhotoMatchStatus() != VerificationStatus.VERIFIED) {
            throw ApiException.badRequest(
                    "Photo match (Level 1) must be completed before liveness verification");
        }

        if (challengeId == null || challengeId.isBlank()) {
            throw ApiException.badRequest("challengeId is required");
        }
        validateVideo(video);
        validatePhotos(profilePhotos);

        int remainingBefore = remainingAttemptsToday(user);
        if (remainingBefore <= 0) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Daily verification attempt limit (3) reached. Try again tomorrow");
        }

        FaceVerificationChallenge challenge = challengeRepository
                .findByChallengeIdAndUserId(challengeId.trim(), user.getId())
                .orElseThrow(() -> ApiException.notFound("Verification challenge not found"));

        if (challenge.isUsed()) {
            throw ApiException.conflict("Verification challenge has already been used");
        }
        if (!challenge.getExpiresAt().isAfter(LocalDateTime.now())) {
            throw ApiException.badRequest("Verification challenge has expired");
        }

        // Mark challenge used (single-use, regardless of outcome)
        challenge.setUsed(true);
        challengeRepository.save(challenge);

        // Call ML service FIRST — before consuming the attempt
        Long userIdForDup = consentDuplicateCheck ? user.getId() : null;
        MlVerificationClient.MlLivenessResponse mlResponse =
                mlVerificationClient.verifyLiveness(challengeId.trim(), video, profilePhotos, userIdForDup);

        // ML call succeeded — NOW consume the attempt
        incrementAttempt(user);

        String decision = mlResponse.decision().trim().toLowerCase(Locale.ROOT);
        boolean duplicateFound = mlResponse.duplicateCheck() != null
                && Boolean.TRUE.equals(mlResponse.duplicateCheck().duplicateFound());

        VerificationStatus livenessStatus;
        VerificationStatus overallStatus;
        boolean success;
        boolean requiresReview = false;
        boolean retryAllowed = false;
        String message;

        if ("pass".equals(decision) && !duplicateFound) {
            livenessStatus = VerificationStatus.VERIFIED;
            overallStatus = VerificationStatus.VERIFIED;
            success = true;
            message = "Identity verified successfully";
            user.setFaceVerified(true);
            user.setLivenessVerified(true);
            user.setVerifiedAt(LocalDateTime.now());
        } else if ("review".equals(decision) || ("pass".equals(decision) && duplicateFound)) {
            livenessStatus = VerificationStatus.UNDER_REVIEW;
            overallStatus = VerificationStatus.UNDER_REVIEW;
            success = true;
            requiresReview = true;
            message = "Your verification is under review";
            decision = "review";
        } else if ("retry".equals(decision)) {
            boolean hasAttemptsLeft = remainingAttemptsToday(user) > 0;
            livenessStatus = hasAttemptsLeft ? VerificationStatus.PENDING_RETRY : VerificationStatus.FAILED;
            overallStatus = livenessStatus;
            success = false;
            retryAllowed = hasAttemptsLeft;
            message = mlResponse.reason() != null && !mlResponse.reason().isBlank()
                    ? mlResponse.reason()
                    : "Please retry verification with clearer lighting";
        } else {
            boolean hasAttemptsLeft = remainingAttemptsToday(user) > 0;
            livenessStatus = hasAttemptsLeft ? VerificationStatus.PENDING_RETRY : VerificationStatus.FAILED;
            overallStatus = livenessStatus;
            success = false;
            retryAllowed = hasAttemptsLeft;
            message = mlResponse.reason() != null && !mlResponse.reason().isBlank()
                    ? mlResponse.reason()
                    : "Verification unsuccessful";
        }

        user.setLivenessStatus(livenessStatus);
        user.setVerificationStatus(overallStatus);
        if (mlResponse.modelVersion() != null && !mlResponse.modelVersion().isBlank()) {
            user.setVerificationModelVersion(mlResponse.modelVersion());
        }
        userRepository.save(user);

        Boolean livenessPassed = mlResponse.liveness() == null ? null : mlResponse.liveness().passed();
        return new LivenessVerificationResponseDTO(
                success,
                overallStatus,
                decision,
                message,
                livenessPassed,
                requiresReview,
                retryAllowed,
                remainingAttemptsToday(user),
                user.getVerificationModelVersion()
        );
    }

    // ─── Status ─────────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public VerificationStatusResponseDTO getStatus(String email) {
        User user = findUserByEmail(email);
        return new VerificationStatusResponseDTO(
                true,
                user.getVerificationStatus(),
                user.getPhotoMatchStatus(),
                user.getLivenessStatus(),
                user.getVerifiedAt(),
                user.getVerificationModelVersion(),
                remainingAttemptsToday(user)
        );
    }

    @Override
    public void deleteFaceTemplate(Long userId) {
        mlVerificationClient.deleteFaceTemplate(userId);
    }

    // ─── Helpers ────────────────────────────────────────────────────────

    private void incrementAttempt(User user) {
        LocalDate today = LocalDate.now();
        if (!today.equals(user.getLastVerificationAttempt())) {
            user.setLastVerificationAttempt(today);
            user.setVerificationAttemptsToday(1);
        } else {
            user.setVerificationAttemptsToday(user.getVerificationAttemptsToday() + 1);
        }
    }

    private int remainingAttemptsToday(User user) {
        LocalDate today = LocalDate.now();
        if (!today.equals(user.getLastVerificationAttempt())) {
            return MAX_ATTEMPTS_PER_DAY;
        }
        return Math.max(0, MAX_ATTEMPTS_PER_DAY - user.getVerificationAttemptsToday());
    }

    private static void validateSelfie(MultipartFile selfie) {
        if (selfie == null || selfie.isEmpty()) {
            throw ApiException.badRequest("Selfie image is required");
        }
        if (selfie.getSize() > MAX_SELFIE_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Selfie must be at most 8 MB");
        }
        String contentType = selfie.getContentType() == null
                ? ""
                : selfie.getContentType().toLowerCase(Locale.ROOT);
        if (!contentType.startsWith("image/")) {
            throw ApiException.badRequest("Selfie must be a valid image file");
        }
    }

    private static void validateVideo(MultipartFile video) {
        if (video == null || video.isEmpty()) {
            throw ApiException.badRequest("Verification video is required");
        }
        if (video.getSize() > MAX_VIDEO_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Video must be at most 40 MB");
        }
        String contentType = video.getContentType() == null
                ? ""
                : video.getContentType().toLowerCase(Locale.ROOT);
        if (!ALLOWED_VIDEO_TYPES.contains(contentType)) {
            throw ApiException.badRequest("Video must be MP4 or WebM");
        }
    }

    private static void validatePhotos(List<MultipartFile> photos) {
        if (photos == null || photos.isEmpty() || photos.size() > MAX_PHOTOS) {
            throw ApiException.badRequest("Provide between 1 and 5 profile photos");
        }
        for (MultipartFile photo : photos) {
            if (photo == null || photo.isEmpty()) {
                throw ApiException.badRequest("Profile photo cannot be empty");
            }
            if (photo.getSize() > MAX_PHOTO_BYTES) {
                throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Each profile photo must be at most 8 MB");
            }
            String contentType = photo.getContentType() == null
                    ? ""
                    : photo.getContentType().toLowerCase(Locale.ROOT);
            if (!contentType.startsWith("image/")) {
                throw ApiException.badRequest("Profile photos must be valid image files");
            }
        }
    }

    private static LocalDateTime parseExpiresAt(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDateTime.now().plusMinutes(10);
        }
        try {
            return LocalDateTime.ofInstant(Instant.parse(raw), ZoneOffset.UTC);
        } catch (RuntimeException ex) {
            try {
                return LocalDateTime.parse(raw);
            } catch (RuntimeException ignored) {
                return LocalDateTime.now().plusMinutes(10);
            }
        }
    }

    private User findUserByEmail(String email) {
        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }
}
