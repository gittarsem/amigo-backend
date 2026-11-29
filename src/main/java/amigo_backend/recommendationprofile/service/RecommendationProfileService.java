
package amigo_backend.recommendationprofile.service;

import amigo_backend.common.exception.ApiException;
import amigo_backend.entity.User;
import amigo_backend.recommendationprofile.dto.RecommendationProfileDTO;
import amigo_backend.recommendationprofile.entity.RecommendationProfile;
import amigo_backend.recommendationprofile.enums.RecommendationDimension;
import amigo_backend.recommendationprofile.repository.RecommendationProfileRepository;
import amigo_backend.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class RecommendationProfileService {

    private static final double WEIGHT_FLOOR = 0.01;
    private static final double SCALE = 10_000.0;

    private final RecommendationProfileRepository recommendationProfileRepository;
    private final UserRepository userRepository;

    @Transactional(readOnly = true)
    public RecommendationProfileDTO getProfile(String email) {

        User user = findUserByEmail(email);

        return recommendationProfileRepository
                .findByUserId(user.getId())
                .map(profile -> new RecommendationProfileDTO(
                        toKeyedMap(normalize(profile.getWeights())),
                        !profile.isWeightsCustomized(),
                        profile.getUpdatedAt()
                ))
                .orElseGet(() -> new RecommendationProfileDTO(
                        toKeyedMap(systemDefaults()),
                        true,
                        null
                ));
    }

    @Transactional
    public RecommendationProfileDTO updateProfile(
            String email,
            RecommendationProfileDTO request
    ) {

        if (request == null) {
            throw ApiException.badRequest("Profile request cannot be empty");
        }

        User user = findUserByEmail(email);
        Map<RecommendationDimension, Double> weights =
                parseWeights(request.weights());

        RecommendationProfile profile = recommendationProfileRepository
                .findByUserId(user.getId())
                .orElseGet(() -> RecommendationProfile.builder()
                        .user(user)
                        .build());

        profile.getWeights().clear();
        profile.getWeights().putAll(weights);
        profile.setWeightsCustomized(true);
        profile.setUpdatedAt(LocalDateTime.now());

        RecommendationProfile saved =
                recommendationProfileRepository.save(profile);

        return new RecommendationProfileDTO(
                toKeyedMap(weights),
                false,
                saved.getUpdatedAt()
        );
    }

    @Transactional
    public RecommendationProfileDTO resetProfile(String email) {

        User user = findUserByEmail(email);

        recommendationProfileRepository
                .findByUserId(user.getId())
                .ifPresent(recommendationProfileRepository::delete);

        return new RecommendationProfileDTO(
                toKeyedMap(systemDefaults()),
                true,
                null
        );
    }

    @Transactional
    public RecommendationProfileDTO saveFirstTimeQuestionnaire(
            String email,
            Map<String, Double> returnedWeights,
            String questionnaireVersion
    ) {

        if (returnedWeights == null || returnedWeights.isEmpty()) {
            throw ApiException.badRequest(
                    "Recommendation weights cannot be empty"
            );
        }

        User user = findUserByEmail(email);

        Map<RecommendationDimension, Double> weights =
                parseWeights(returnedWeights);

        RecommendationProfile profile =
                recommendationProfileRepository.findByUserId(user.getId())
                        .orElseGet(() -> RecommendationProfile.builder()
                                .user(user)
                                .build());

        profile.getWeights().clear();
        profile.getWeights().putAll(weights);
        profile.setQuestionnaireCompleted(true);
        profile.setWeightsCustomized(true);
        if (questionnaireVersion != null && !questionnaireVersion.isBlank()) {
            profile.setQuestionnaireVersion(questionnaireVersion);
        }
        profile.setUpdatedAt(LocalDateTime.now());

        RecommendationProfile saved =
                recommendationProfileRepository.save(profile);

        return new RecommendationProfileDTO(
                toKeyedMap(weights),
                false,
                saved.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public boolean isQuestionnaireCompleted(String email) {

        User user = findUserByEmail(email);

        return recommendationProfileRepository.findByUserId(user.getId())
                .map(RecommendationProfile::isQuestionnaireCompleted)
                .orElse(false);
    }

    @Transactional(readOnly = true)
    public String getQuestionnaireVersion(String email) {

        User user = findUserByEmail(email);

        return recommendationProfileRepository.findByUserId(user.getId())
                .map(RecommendationProfile::getQuestionnaireVersion)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public boolean hasCustomizedWeights(String email) {

        User user = findUserByEmail(email);

        return recommendationProfileRepository.findByUserId(user.getId())
                .map(RecommendationProfile::isWeightsCustomized)
                .orElse(false);
    }

    @Transactional
    public RecommendationProfileDTO resetForReconduct(String email) {

        User user = findUserByEmail(email);

        RecommendationProfile profile =
                recommendationProfileRepository.findByUserId(user.getId())
                        .orElseGet(() -> RecommendationProfile.builder()
                                .user(user)
                                .build());

        profile.getWeights().clear();
        profile.getWeights().putAll(systemDefaults());

        profile.setQuestionnaireCompleted(false);
        profile.setWeightsCustomized(false);
        profile.setQuestionnaireVersion(null);
        profile.setUpdatedAt(LocalDateTime.now());

        RecommendationProfile saved =
                recommendationProfileRepository.save(profile);

        return new RecommendationProfileDTO(
                toKeyedMap(systemDefaults()),
                true,
                saved.getUpdatedAt()
        );
    }

    @Transactional(readOnly = true)
    public Long getUserId(String email) {
        return findUserByEmail(email).getId();
    }

    @Transactional(readOnly = true)
    public Map<String, Double> getDefaultWeightsForEmail(String email) {

        User user = findUserByEmail(email);

        return toKeyedMap(getDefaultWeights(user.getId()));
    }

    @Transactional(readOnly = true)
    public Map<RecommendationDimension, Double> getDefaultWeights(
            Long userId
    ) {

        if (userId == null) {
            throw ApiException.badRequest("User ID cannot be empty");
        }

        return recommendationProfileRepository
                .findByUserId(userId)
                .map(profile -> normalize(profile.getWeights()))
                .orElseGet(this::systemDefaults);
    }

    public Map<RecommendationDimension, Double> applyDeltaAdjustments(
            Map<RecommendationDimension, Double> defaultWeights,
            Map<String, Double> deltas
    ) {

        Map<RecommendationDimension, Double> adjusted =
                copyWeights(defaultWeights);

        if (deltas != null) {
            deltas.forEach((key, delta) -> {

                RecommendationDimension dimension =
                        RecommendationDimension.fromKey(key)
                                .orElseThrow(() -> ApiException.badRequest(
                                        "Unknown weight dimension: " + key
                                ));

                if (delta == null || !Double.isFinite(delta)
                        || delta < -1.0 || delta > 1.0) {

                    throw ApiException.badRequest(
                            "Delta for " + key + " must be between -1 and 1"
                    );
                }

                adjusted.merge(dimension, delta, Double::sum);
            });
        }

        return normalize(adjusted);
    }

    public Map<RecommendationDimension, Double> applyAdjustments(
            Map<RecommendationDimension, Double> defaultWeights,
            Collection<Map<RecommendationDimension, Double>> impacts
    ) {

        Map<RecommendationDimension, Double> adjusted =
                copyWeights(defaultWeights);

        if (impacts != null) {
            for (Map<RecommendationDimension, Double> impact : impacts) {

                if (impact == null) {
                    throw ApiException.badRequest(
                            "Adjustment impact cannot be null"
                    );
                }

                impact.forEach((dimension, delta) -> {

                    if (dimension == null || delta == null
                            || !Double.isFinite(delta)) {

                        throw ApiException.badRequest(
                                "Invalid recommendation adjustment"
                        );
                    }

                    adjusted.merge(dimension, delta, Double::sum);
                });
            }
        }

        return normalize(adjusted);
    }

    @Transactional(readOnly = true)
    public Map<RecommendationDimension, Double> normalizeExternalWeights(
            Map<String, Double> input
    ) {
        return parseWeights(input);
    }

    public Map<String, Double> toKeyedMap(
            Map<RecommendationDimension, Double> weights
    ) {

        Map<String, Double> keyed = new LinkedHashMap<>();

        if (weights == null) {
            throw ApiException.badRequest("Weights cannot be null");
        }

        for (RecommendationDimension dimension
                : RecommendationDimension.values()) {

            keyed.put(
                    dimension.getKey(),
                    weights.getOrDefault(
                            dimension,
                            dimension.getDefaultWeight()
                    )
            );
        }

        return keyed;
    }

    private Map<RecommendationDimension, Double> systemDefaults() {

        Map<RecommendationDimension, Double> weights =
                new EnumMap<>(RecommendationDimension.class);

        for (RecommendationDimension dimension
                : RecommendationDimension.values()) {

            weights.put(
                    dimension,
                    dimension.getDefaultWeight()
            );
        }

        return weights;
    }

    private Map<RecommendationDimension, Double> copyWeights(
            Map<RecommendationDimension, Double> weights
    ) {

        if (weights == null) {
            throw ApiException.badRequest(
                    "Default recommendation weights cannot be null"
            );
        }

        Map<RecommendationDimension, Double> copy =
                new EnumMap<>(RecommendationDimension.class);

        copy.putAll(weights);

        return copy;
    }

    private Map<RecommendationDimension, Double> normalize(
            Map<RecommendationDimension, Double> weights
    ) {

        if (weights == null) {
            throw ApiException.badRequest("Weights cannot be null");
        }

        Map<RecommendationDimension, Double> normalized =
                new EnumMap<>(RecommendationDimension.class);

        double total = 0.0;

        for (RecommendationDimension dimension
                : RecommendationDimension.values()) {

            Double inputValue = weights.get(dimension);

            if (inputValue != null && !Double.isFinite(inputValue)) {
                throw ApiException.badRequest(
                        "Invalid weight for " + dimension.getKey()
                );
            }

            double value = Math.max(
                    WEIGHT_FLOOR,
                    inputValue != null
                            ? inputValue
                            : dimension.getDefaultWeight()
            );

            normalized.put(dimension, value);
            total += value;
        }

        double sum = 0.0;

        RecommendationDimension largest =
                RecommendationDimension.INTEREST;

        for (RecommendationDimension dimension
                : RecommendationDimension.values()) {

            double value = round(normalized.get(dimension) / total);

            normalized.put(dimension, value);
            sum += value;

            if (value > normalized.get(largest)) {
                largest = dimension;
            }
        }

        double remainder = round(1.0 - sum);

        if (remainder != 0.0) {
            normalized.put(
                    largest,
                    round(normalized.get(largest) + remainder)
            );
        }

        return normalized;
    }

    private Map<RecommendationDimension, Double> parseWeights(
            Map<String, Double> input
    ) {

        if (input == null || input.isEmpty()) {
            throw ApiException.badRequest(
                    "Recommendation weights cannot be empty"
            );
        }

        Map<RecommendationDimension, Double> weights =
                new EnumMap<>(RecommendationDimension.class);

        input.forEach((key, value) -> {

            RecommendationDimension dimension =
                    RecommendationDimension.fromKey(key)
                            .orElseThrow(() -> ApiException.badRequest(
                                    "Unknown weight dimension: " + key
                            ));

            if (value == null || !Double.isFinite(value)
                    || value < 0 || value > 100) {

                throw ApiException.badRequest(
                        "Weight for " + key + " must be between 0 and 100"
                );
            }

            weights.put(dimension, value);
        });

        if (weights.size() != RecommendationDimension.values().length) {

            throw ApiException.badRequest(
                    "weights must include all dimensions: interest, event_fit, "
                            + "social_fit, prefs, intent_fit, location, availability"
            );
        }

        double total = weights.values()
                .stream()
                .mapToDouble(Double::doubleValue)
                .sum();

        if (total <= 0.0) {
            throw ApiException.badRequest(
                    "At least one weight must be above 0"
            );
        }

        weights.replaceAll(
                (dimension, value) -> value / total
        );

        return normalize(weights);
    }

    private User findUserByEmail(String email) {

        if (email == null || email.isBlank()) {
            throw ApiException.badRequest("User email cannot be empty");
        }

        return userRepository.findByEmail(email)
                .orElseThrow(() -> ApiException.notFound("User not found"));
    }

    private static double round(double value) {
        return Math.round(value * SCALE) / SCALE;
    }
}
