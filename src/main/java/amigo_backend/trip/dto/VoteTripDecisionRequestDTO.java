package amigo_backend.trip.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** Vote on an open group decision (API reference 7.20): one of its {@code options}. */
public record VoteTripDecisionRequestDTO(

        @NotBlank(message = "option is required")
        @Pattern(regexp = "^[A-Za-z0-9 _-]{1,40}$", message = "option must be one of the decision's options")
        String option
) {
}
