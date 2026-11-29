package amigo_backend.trip.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A chat message to the trip planner, in any language. */
public record SendTripMessageRequestDTO(

        @NotBlank(message = "text is required")
        @Size(max = 2000, message = "text can be at most 2000 characters")
        String text
) {
}
