
package amigo_backend.recommendationprofile.controller;

import amigo_backend.recommendation.service.MlQuestionnaireClient;
import amigo_backend.dto.event.EventPreferenceDTO;
import amigo_backend.service.EventPreferenceService;
import amigo_backend.recommendationprofile.dto.FirstTimeAnswersRequestDTO;
import amigo_backend.recommendationprofile.dto.EventWeightsUpdateRequestDTO;
import amigo_backend.recommendationprofile.dto.QuestionnaireStatusDTO;
import amigo_backend.recommendationprofile.dto.RecommendationProfileDTO;
import amigo_backend.recommendationprofile.dto.WeightUpdateRequestDTO;
import amigo_backend.recommendationprofile.service.RecommendationProfileService;
import tools.jackson.databind.JsonNode;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/match")
@RequiredArgsConstructor
public class RecommendationQuestionnaireController {

    private final MlQuestionnaireClient mlQuestionnaireClient;
    private final RecommendationProfileService profileService;
    private final EventPreferenceService eventPreferenceService;

    @GetMapping("/questionnaire/first-time")
    public ResponseEntity<JsonNode> getFirstTimeQuestions() {
        return ResponseEntity.ok(
                mlQuestionnaireClient.getFirstTimeQuestions()
        );
    }

    @GetMapping("/questionnaire/event-specific")
    public ResponseEntity<JsonNode> getEventSpecificQuestions() {
        return ResponseEntity.ok(
                mlQuestionnaireClient.getEventSpecificQuestions()
        );
    }

    @GetMapping("/questionnaire/status")
    public ResponseEntity<QuestionnaireStatusDTO> getQuestionnaireStatus(
            Authentication authentication
    ) {
        String email = authentication.getName();

        boolean completed = profileService.isQuestionnaireCompleted(email);

        return ResponseEntity.ok(
                new QuestionnaireStatusDTO(
                        completed,
                        profileService.hasCustomizedWeights(email),
                        profileService.getQuestionnaireVersion(email),
                        profileService.getDefaultWeightsForEmail(email)
                )
        );
    }

    @PostMapping("/users/me/weights/first-time")
    public ResponseEntity<RecommendationProfileDTO> submitFirstTimeAnswers(
            Authentication authentication,
            @Valid @RequestBody FirstTimeAnswersRequestDTO request
    ) {
        JsonNode mlResponse =
                mlQuestionnaireClient.submitFirstTimeAnswers(
                        authenticatedUserId(authentication.getName()),
                        request.answers(),
                        request.customWeights()
                );

        Map<String, Double> weights = extractWeights(mlResponse);

        String version = textOrNull(
                mlResponse,
                "questionnaire_version",
                "questionnaireVersion",
                "version"
        );

        return ResponseEntity.ok(
                profileService.saveFirstTimeQuestionnaire(
                        authentication.getName(),
                        weights,
                        version
                )
        );
    }

    @GetMapping("/users/me/weights")
    public ResponseEntity<RecommendationProfileDTO> getDefaultWeights(
            Authentication authentication
    ) {
        return ResponseEntity.ok(
                profileService.getProfile(authentication.getName())
        );
    }

    @PutMapping("/users/me/weights")
    public ResponseEntity<RecommendationProfileDTO> updateDefaultWeights(
            Authentication authentication,
            @Valid @RequestBody WeightUpdateRequestDTO request
    ) {
        return ResponseEntity.ok(
                profileService.updateProfile(
                        authentication.getName(),
                        new RecommendationProfileDTO(
                                request.weights(),
                                false,
                                null
                        )
                )
        );
    }

    @PostMapping("/users/me/weights/reconduct")
    public ResponseEntity<RecommendationProfileDTO> reconduct(
            Authentication authentication
    ) {
        mlQuestionnaireClient.reconduct(
                authenticatedUserId(authentication.getName())
        );

        return ResponseEntity.ok(
                profileService.resetForReconduct(authentication.getName())
        );
    }

    @GetMapping("/users/me/events/{eventId}/weights")
    public ResponseEntity<EventPreferenceDTO> getEventWeights(
            Authentication authentication,
            @PathVariable Long eventId
    ) {
        return ResponseEntity.ok(
                eventPreferenceService.getMyPreferences(
                        authentication.getName(),
                        eventId
                )
        );
    }

    @PostMapping("/users/me/events/{eventId}/weights")
    public ResponseEntity<EventPreferenceDTO> saveEventWeights(
            Authentication authentication,
            @PathVariable Long eventId,
            @Valid @RequestBody EventWeightsUpdateRequestDTO request
    ) {
        if ((request.answers() == null || request.answers().isEmpty())
                && (request.deltaAdjustments() == null
                || request.deltaAdjustments().isEmpty())
                && (request.weights() == null
                || request.weights().isEmpty())) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Provide answers, deltaAdjustments, or weights"
            );
        }

        Map<String, Object> mlPayload = new LinkedHashMap<>();

        if (request.answers() != null && !request.answers().isEmpty()) {
            mlPayload.putAll(request.answers());
        } else if (request.deltaAdjustments() != null
                && !request.deltaAdjustments().isEmpty()) {

            mlPayload.putAll(request.deltaAdjustments());

        } else if (request.weights() != null) {
            mlPayload.putAll(request.weights());
        }

        mlQuestionnaireClient.submitEventWeights(
                authenticatedUserId(authentication.getName()),
                eventId,
                mlPayload
        );

        return ResponseEntity.ok(
                eventPreferenceService.saveFlexiblePreferences(
                        authentication.getName(),
                        eventId,
                        request.answers(),
                        request.deltaAdjustments(),
                        request.weights(),
                        request.originLatitude(),
                        request.originLongitude()
                )
        );
    }

    private Long authenticatedUserId(String email) {
        return profileService.getUserId(email);
    }

    private static Map<String, Double> extractWeights(JsonNode response) {

        if (response == null || response.isNull() || response.isMissingNode()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "ML response was empty"
            );
        }

        JsonNode node = response.path("weights");

        if (!node.isObject()) {
            node = response.path("default_weights");
        }

        if (!node.isObject()) {
            node = response.path("weights_used");
        }

        if (!node.isObject()) {
            node = response.path("recommendation_weights");
        }

        if (!node.isObject()) {
            node = response.path("recommendation_profile")
                    .path("weights");
        }

        if (!node.isObject()) {
            node = response.path("effective_weights");
        }

        if (!node.isObject()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "ML response did not contain a weights object"
            );
        }

        Map<String, Double> weights = new LinkedHashMap<>();

        for (Map.Entry<String, JsonNode> field : node.properties()) {
            JsonNode value = field.getValue();

            if (!value.isNumber()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "ML returned a non-numeric weight for " + field.getKey()
                );
            }

            weights.put(
                    field.getKey(),
                    value.asDouble()
            );
        }

        return weights;
    }

    private static String textOrNull(
            JsonNode node,
            String... names
    ) {
        for (String name : names) {
            JsonNode value = node.get(name);

            if (value != null && value.isTextual()) {
                return value.asText();
            }
        }

        return null;
    }
}
