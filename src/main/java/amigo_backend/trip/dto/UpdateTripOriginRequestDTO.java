package amigo_backend.trip.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Change the city you travel from (API reference 7.16). Your travel legs are rebuilt. */
public record UpdateTripOriginRequestDTO(

        @NotBlank(message = "originCity is required")
        @Size(max = 100, message = "originCity is too long")
        String originCity
) {
}
