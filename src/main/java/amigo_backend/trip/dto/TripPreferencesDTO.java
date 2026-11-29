package amigo_backend.trip.dto;

import amigo_backend.common.exception.ApiException;
import amigo_backend.trip.service.TripInputRules;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Trip planner preferences (API reference 7.0). Every field is optional:
 * the planner uses its default for anything left out. The ML service does not
 * check the types of these values itself, so Spring does.
 */
public record TripPreferencesDTO(

        @Pattern(regexp = "^(budget|balanced|premium)$",
                message = "budgetBand must be budget, balanced or premium")
        String budgetBand,

        @Min(value = 1, message = "hotelMinStars must be between 1 and 5")
        @Max(value = 5, message = "hotelMinStars must be between 1 and 5")
        Integer hotelMinStars,

        @DecimalMin(value = "0.5", message = "maxDistanceKm must be between 0.5 and 50")
        @DecimalMax(value = "50", message = "maxDistanceKm must be between 0.5 and 50")
        Double maxDistanceKm,

        Boolean vegOnly,

        // Each interest is checked in toMlPreferences().
        @Size(max = 10, message = "At most 10 interests")
        List<String> interests,

        Boolean travellingSolo,

        @Min(value = 0, message = "extraDays must be between 0 and 4")
        @Max(value = 4, message = "extraDays must be between 0 and 4")
        Integer extraDays,

        @Min(value = 1, message = "rooms must be between 1 and 20")
        @Max(value = 20, message = "rooms must be between 1 and 20")
        Integer rooms,

        @Pattern(regexp = "^(en|hi|hinglish)$", message = "lang must be en, hi or hinglish")
        String lang
) {

    private static final java.util.regex.Pattern INTEREST =
            java.util.regex.Pattern.compile(TripInputRules.INTEREST_REGEX);

    /**
     * The preferences that were set, with the ML service's snake_case keys.
     *
     * @throws ApiException 400 when an interest is not a short word
     */
    public Map<String, Object> toMlPreferences() {

        Map<String, Object> prefs = new LinkedHashMap<>();

        putIfSet(prefs, "budget_band", budgetBand);
        putIfSet(prefs, "hotel_min_stars", hotelMinStars);
        // Half-kilometre steps: near-identical requests then share the ML service's draft cache.
        putIfSet(prefs, "max_distance_km", maxDistanceKm == null ? null : Math.round(maxDistanceKm * 2) / 2.0);
        putIfSet(prefs, "veg_only", vegOnly);
        putIfSet(prefs, "interests", interests == null ? null : cleanInterests(interests));
        putIfSet(prefs, "travelling_solo", travellingSolo);
        putIfSet(prefs, "extra_days", extraDays);
        putIfSet(prefs, "rooms", rooms);
        putIfSet(prefs, "lang", lang);

        return prefs;
    }

    private static List<String> cleanInterests(List<String> interests) {

        List<String> cleaned = new ArrayList<>();

        for (String interest : interests) {

            String value = interest == null ? "" : interest.strip().replaceAll("\\s+", " ");

            if (!INTEREST.matcher(value).matches()) {
                throw ApiException.badRequest("Interests must be short words, e.g. \"museum\"");
            }

            cleaned.add(value);
        }

        return List.copyOf(cleaned);
    }

    private static void putIfSet(Map<String, Object> prefs, String key, Object value) {
        if (value != null) {
            prefs.put(key, value);
        }
    }
}
