package amigo_backend.dto.verification;

import amigo_backend.enums.VerificationStatus;

public record LivenessVerificationResponseDTO(
        boolean success,
        VerificationStatus verificationStatus,
        String decision,
        String message,
        Boolean livenessResult,
        boolean requiresReview,
        boolean retryAllowed,
        int remainingAttempts,
        String modelVersion
) {
}
