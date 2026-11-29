package amigo_backend.trip.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Plan a trip around an event. The signed-in user becomes the creator;
 * {@code originCity} defaults to the city on their profile.
 */
public record CreateTripRequestDTO(

        @NotNull(message = "eventId is required")
        @Positive(message = "eventId must be a valid event id")
        Long eventId,

        @Size(max = 100, message = "originCity is too long")
        String originCity,

        // @Valid on the list validates each member; null entries are rejected by the service.
        @Size(max = 20, message = "Too many members")
        @Valid
        List<TripMemberRequestDTO> members,

        @Valid
        TripPreferencesDTO prefs
) {
}
