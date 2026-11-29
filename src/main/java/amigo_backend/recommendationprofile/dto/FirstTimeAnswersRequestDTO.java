package amigo_backend.recommendationprofile.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record FirstTimeAnswersRequestDTO(
        @NotEmpty(message = "answers are required")
        @Size(min = 10, max = 10, message = "Exactly 10 answers are required")
        Map<String, String> answers,

        @JsonProperty("custom_weights")
        Map<String, Double> customWeights
) {
}
