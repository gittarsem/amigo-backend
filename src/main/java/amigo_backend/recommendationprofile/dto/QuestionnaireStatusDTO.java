package amigo_backend.recommendationprofile.dto;

import java.util.Map;

public record QuestionnaireStatusDTO(
        boolean firstTimeQuestionnaireCompleted,
        boolean hasCustomDefaultWeights,
        String questionnaireVersion,
        Map<String, Double> effectiveDefaultWeights
) { }
