package amigo_backend.controller;

import amigo_backend.dto.verification.ChallengeResponseDTO;
import amigo_backend.dto.verification.LivenessVerificationResponseDTO;
import amigo_backend.dto.verification.PhotoMatchResponseDTO;
import amigo_backend.dto.verification.VerificationStatusResponseDTO;
import amigo_backend.verification.service.FaceVerificationService;
import amigo_backend.verification.service.MlVerificationClient.MlVerificationException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/verification")
@RequiredArgsConstructor
public class VerificationController {

    private final FaceVerificationService faceVerificationService;

    // ─── Level 1: Photo Match ───────────────────────────────────────────

    @PostMapping(value = "/photo-match", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<PhotoMatchResponseDTO> verifyPhotoMatch(
            Authentication authentication,
            @RequestParam("selfie") MultipartFile selfie,
            @RequestParam("profilePhotos") List<MultipartFile> profilePhotos
    ) {
        return ResponseEntity.ok(faceVerificationService.verifyPhotoMatch(
                authentication.getName(),
                selfie,
                profilePhotos
        ));
    }

    // ─── Level 2: Liveness ──────────────────────────────────────────────

    @PostMapping("/challenge")
    public ResponseEntity<ChallengeResponseDTO> generateChallenge(Authentication authentication) {
        return ResponseEntity.ok(faceVerificationService.generateChallenge(authentication.getName()));
    }

    @PostMapping(value = "/liveness", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<LivenessVerificationResponseDTO> verifyLiveness(
            Authentication authentication,
            @RequestParam("challengeId") String challengeId,
            @RequestParam("video") MultipartFile video,
            @RequestParam("profilePhotos") List<MultipartFile> profilePhotos,
            @RequestParam(value = "consentDuplicateCheck", defaultValue = "false") boolean consentDuplicateCheck
    ) {
        return ResponseEntity.ok(faceVerificationService.verifyLiveness(
                authentication.getName(),
                challengeId,
                video,
                profilePhotos,
                consentDuplicateCheck
        ));
    }

    // ─── Status ─────────────────────────────────────────────────────────

    @GetMapping("/status")
    public ResponseEntity<VerificationStatusResponseDTO> getStatus(Authentication authentication) {
        return ResponseEntity.ok(faceVerificationService.getStatus(authentication.getName()));
    }

    // ─── Error Handling ─────────────────────────────────────────────────

    @ExceptionHandler(MlVerificationException.class)
    public ResponseEntity<VerificationErrorResponse> handleMlError(MlVerificationException ex) {
        return ResponseEntity
                .status(ex.getStatus())
                .body(new VerificationErrorResponse(
                        false,
                        ex.getErrorCode(),
                        ex.getMessage(),
                        ex.isRetryAllowed()
                ));
    }

    public record VerificationErrorResponse(
            boolean success,
            String error,
            String message,
            boolean retryAllowed
    ) {
    }
}
