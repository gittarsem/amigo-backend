package amigo_backend.trip.service;

import amigo_backend.common.exception.ApiException;

import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Checks on values Spring forwards to the ML trip planner. Identifiers become
 * URL path segments there, and names and cities are shown to the planner (an
 * LLM), so they are held to a strict shape.
 */
public final class TripInputRules {

    /** Trip, item, decision, job and place ids, e.g. "21aa3e2ba229", "n2562631544", "lp655731e0". */
    public static final String ID_REGEX = "^[A-Za-z0-9_-]{1,64}$";

    /** Slots that hold catalog places (the others are built by the planner's code). */
    public static final String PLACE_SLOT_REGEX = "^(stay|before_show|after_show|explore)$";

    /** A preference interest such as "museum" or "street food". */
    public static final String INTEREST_REGEX = "^[\\p{L}\\p{M}][\\p{L}\\p{M} &'-]{0,39}$";

    /** A pinned start time, "HH:MM". */
    public static final String TIME_REGEX = "^([01][0-9]|2[0-3]):[0-5][0-9]$";

    private static final Pattern ID = Pattern.compile(ID_REGEX);

    /** Letters (any script), spaces and . , ' ( ) -: "Navi Mumbai", "Thiruvananthapuram", "पुणे". */
    private static final Pattern CITY = Pattern.compile("^[\\p{L}\\p{M}][\\p{L}\\p{M} .,'()-]{1,79}$");

    private static final Pattern EMAIL_LIKE = Pattern.compile("@");
    private static final Pattern PHONE_LIKE = Pattern.compile("\\d{4,}");
    private static final int MAX_FIRST_NAME_LENGTH = 40;

    private TripInputRules() {
    }

    /** The id itself, or 400 when it is not a planner id. */
    public static String requireId(String value, String label) {

        if (value == null || !ID.matcher(value).matches()) {
            throw ApiException.badRequest("Invalid " + label);
        }

        return value;
    }

    /** The optional id, or 400 when present but malformed. */
    public static String optionalId(String value, String label) {
        return value == null || value.isBlank() ? null : requireId(value, label);
    }

    /**
     * A city typed by the user: null when blank, the cleaned name when valid,
     * otherwise 400.
     */
    public static String cityOrNull(String raw, String field) {

        if (raw == null || raw.isBlank()) {
            return null;
        }

        return validCity(raw).orElseThrow(() -> ApiException.badRequest(
                field + " must be a city name, e.g. \"Pune\""
        ));
    }

    /** The cleaned city name, or empty when it does not look like one (e.g. a profile field with digits). */
    public static Optional<String> validCity(String raw) {

        if (raw == null) {
            return Optional.empty();
        }

        String city = raw.strip().replaceAll("\\s+", " ");

        return CITY.matcher(city).matches()
                ? Optional.of(city)
                : Optional.empty();
    }

    /**
     * The first name shown to the planner. The API reference says never to
     * send phone numbers or emails, so a name that looks like either is
     * replaced by an empty string.
     */
    public static String safeFirstName(String raw) {

        if (raw == null) {
            return "";
        }

        String name = raw.replaceAll("\\p{Cntrl}", " ")
                .strip()
                .replaceAll("\\s+", " ");

        if (EMAIL_LIKE.matcher(name).find() || PHONE_LIKE.matcher(name).find()) {
            return "";
        }

        return truncate(name, MAX_FIRST_NAME_LENGTH).strip();
    }

    /**
     * At most {@code maxCodePoints} characters. Counts code points, so an
     * emoji is never cut in half (a lone surrogate makes the ML service fail
     * when it stores the text).
     */
    public static String truncate(String text, int maxCodePoints) {

        if (text.codePointCount(0, text.length()) <= maxCodePoints) {
            return text;
        }

        return text.substring(0, text.offsetByCodePoints(0, maxCodePoints));
    }
}
