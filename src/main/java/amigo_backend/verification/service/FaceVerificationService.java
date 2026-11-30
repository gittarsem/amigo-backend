package amigo_backend.verification.service;

import amigo_backend.dto.verification.ChallengeResponseDTO;
import amigo_backend.dto.verification.LivenessVerificationResponseDTO;
import amigo_backend.dto.verification.PhotoMatchResponseDTO;
import amigo_backend.dto.verification.VerificationStatusResponseDTO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface FaceVerificationService {

    PhotoMatchResponseDTO verifyPhotoMatch(
            String email,
            MultipartFile selfie,
            List<MultipartFile> profilePhotos
    );

    ChallengeResponseDTO generateChallenge(String email);

    LivenessVerificationResponseDTO verifyLiveness(
            String email,
            String challengeId,
            MultipartFile video,
            List<MultipartFile> profilePhotos,
            boolean consentDuplicateCheck
    );

    VerificationStatusResponseDTO getStatus(String email);

    void deleteFaceTemplate(Long userId);
}
