package amigo_backend.recommendationprofile.dto;


import jakarta.validation.constraints.NotEmpty;
import java.util.Map;

public record WeightUpdateRequestDTO(
        @NotEmpty(message = "weights are required")
        Map<String, Double> weights
) { }
