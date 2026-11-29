package amigo_backend.trip.dto;

import amigo_backend.trip.service.TripInputRules;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * Move a place to another slot or day, or pin its start time (API reference
 * 7.9). At least one of slot, day and start is required.
 */
public record UpdateTripItemRequestDTO(

        @NotNull(message = "ifVersion is required: send the version you are looking at")
        @PositiveOrZero(message = "ifVersion must be 0 or more")
        Integer ifVersion,

        @Pattern(regexp = TripInputRules.PLACE_SLOT_REGEX,
                message = "slot must be stay, before_show, after_show or explore")
        String slot,

        @Min(value = 0, message = "day must be between 0 and 5")
        @Max(value = 5, message = "day must be between 0 and 5")
        Integer day,

        @Pattern(regexp = TripInputRules.TIME_REGEX, message = "start must be a time like 13:00")
        String start
) {

    public boolean hasChange() {
        return slot != null || day != null || start != null;
    }
}
