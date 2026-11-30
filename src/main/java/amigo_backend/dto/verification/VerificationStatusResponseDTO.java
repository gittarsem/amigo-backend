package amigo_backend.dto.verification;

import amigo_backend.enums.VerificationStatus;

import java.time.LocalDateTime;

public record VerificationStatusResponseDTO(
        boolean success,
        VerificationStatus verificationStatus,
        VerificationStatus photoMatchStatus,
        VerificationStatus livenessStatus,
        LocalDateTime verifiedAt,
        String modelVersion,
        int remainingAttempts
) {
}
