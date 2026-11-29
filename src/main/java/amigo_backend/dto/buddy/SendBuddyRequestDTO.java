package amigo_backend.dto.buddy;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

public record SendBuddyRequestDTO(
        @NotNull(message = "receiverId is required")
        Long receiverId,
        Long eventId,
        @DecimalMin(value = "0.0", message = "compatibilityScore must be at least 0")
        @DecimalMax(value = "100.0", message = "compatibilityScore must be at most 100")
        BigDecimal compatibilityScore
) {
}
