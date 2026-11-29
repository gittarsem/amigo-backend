package amigo_backend.recommendationprofile.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Size;
import java.util.Map;

public record EventWeightsUpdateRequestDTO(
        @Size(max = 10)
        Map<String, String> answers,

        Map<String, Double> deltaAdjustments,

        Map<String, Double> weights,

        @DecimalMin("-90.0")
        @DecimalMax("90.0")
        Double originLatitude,

        @DecimalMin("-180.0")
        @DecimalMax("180.0")
        Double originLongitude
) { }
