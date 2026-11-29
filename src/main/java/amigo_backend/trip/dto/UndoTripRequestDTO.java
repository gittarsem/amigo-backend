package amigo_backend.trip.dto;

import jakarta.validation.constraints.PositiveOrZero;

/** Undo the last change (API reference 7.11). {@code ifVersion} is optional. */
public record UndoTripRequestDTO(

        @PositiveOrZero(message = "ifVersion must be 0 or more")
        Integer ifVersion
) {
}
