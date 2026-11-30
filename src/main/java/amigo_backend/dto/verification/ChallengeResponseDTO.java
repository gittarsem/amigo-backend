package amigo_backend.dto.verification;

import amigo_backend.enums.VerificationStatus;

import java.time.LocalDateTime;
import java.util.List;

public record ChallengeResponseDTO(
        boolean success,
        VerificationStatus verificationStatus,
        String challengeId,
        List<String> instructions,
        LocalDateTime expiresAt
) {
}
