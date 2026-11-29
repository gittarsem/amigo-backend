package amigo_backend.trip.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Someone travelling with the creator. They must be one of the creator's
 * connections. {@code originCity} defaults to the city on their profile.
 */
public record TripMemberRequestDTO(

        @NotNull(message = "Each member needs a userId")
        @Positive(message = "Each member needs a valid userId")
        Long userId,

        @Size(max = 100, message = "originCity is too long")
        String originCity
) {
}
