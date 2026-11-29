package amigo_backend.recommendation.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.Map;

public record BuddyRecommendationRequestDTO(

        @NotNull(message = "eventId is required")
        Long eventId,

        @Min(1)
        @Max(50)
        Integer limit,

        Map<String, Double> customWeights,

        Boolean useEventAdjustments

) {
    public Integer effectiveLimit() {
        return limit == null ? 10 : limit;
    }

    public boolean shouldUseEventAdjustments() {
        return useEventAdjustments == null || useEventAdjustments;
    }
}