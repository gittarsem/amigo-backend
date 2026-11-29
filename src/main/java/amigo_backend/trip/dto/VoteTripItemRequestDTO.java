package amigo_backend.trip.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/** Thumbs up (1), thumbs down (-1) or clear your vote (0) on an item (API reference 7.18). */
public record VoteTripItemRequestDTO(

        @NotNull(message = "value is required")
        @Min(value = -1, message = "value must be 1, -1 or 0")
        @Max(value = 1, message = "value must be 1, -1 or 0")
        Integer value
) {
}
