package amigo_backend.trip.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Add one of your connections to a trip (API reference 7.15).
 * {@code originCity} defaults to the city on their profile.
 */
public record AddTripMemberRequestDTO(

        @NotNull(message = "userId is required")
        @Positive(message = "userId must be a valid user id")
        Long userId,

        @Size(max = 100, message = "originCity is too long")
        String originCity
) {
}
