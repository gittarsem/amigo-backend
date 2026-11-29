package amigo_backend.trip.dto;

import amigo_backend.trip.service.TripInputRules;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Add a catalog place to a slot (API reference 7.8). Adding to "stay" replaces the hotel. */
public record AddTripItemRequestDTO(

        @NotNull(message = "ifVersion is required: send the version you are looking at")
        @PositiveOrZero(message = "ifVersion must be 0 or more")
        Integer ifVersion,

        @NotNull(message = "slot is required")
        @Pattern(regexp = TripInputRules.PLACE_SLOT_REGEX,
                message = "slot must be stay, before_show, after_show or explore")
        String slot,

        @NotBlank(message = "placeId is required")
        @Pattern(regexp = TripInputRules.ID_REGEX, message = "placeId is not a valid place id")
        String placeId,

        @Min(value = 0, message = "day must be between 0 and 5")
        @Max(value = 5, message = "day must be between 0 and 5")
        Integer day,

        @Size(max = 300, message = "note can be at most 300 characters")
        String note
) {
}
