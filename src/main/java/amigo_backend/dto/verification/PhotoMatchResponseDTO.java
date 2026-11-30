package amigo_backend.dto.verification;

import amigo_backend.enums.VerificationStatus;

public record PhotoMatchResponseDTO(
        boolean success,
        VerificationStatus photoMatchStatus,
        VerificationStatus verificationStatus,
        String decision,
        String message,
        boolean requiresReview,
        boolean retryAllowed,
        int remainingAttempts,
        String modelVersion
) {
}
