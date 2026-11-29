package amigo_backend.trip.client;

import amigo_backend.trip.service.TripInputRules;
import org.springframework.http.HttpStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an ML trip planner error ({@code {"detail": "..."}}) into the status
 * and message the app sees. Details the API reference marks as user-facing
 * (rule violations, conflicts, limits) are passed on; anything that could
 * reveal ML internals (5xx text, token or storage problems) is replaced.
 */
final class MlTripErrors {

    static final String UNAVAILABLE = "The trip planner is not available right now. Try again in a few minutes";

    private static final int MAX_DETAIL_LENGTH = 300;
    private static final String NO_CATALOG_PREFIX = "no catalog for ";

    private MlTripErrors() {
    }

    static TripPlannerException fromResponse(int status, String body) {

        String detail = detail(body);
        String code = "ML_HTTP_" + status;

        return switch (status) {
            case 400 -> new TripPlannerException(HttpStatus.BAD_REQUEST, code,
                    orDefault(detail, "The trip planner could not make this change"));
            // A wrong or missing X-Service-Token is our configuration problem, not the user's.
            case 401 -> new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, code, UNAVAILABLE);
            case 403 -> new TripPlannerException(HttpStatus.FORBIDDEN, code, "You are not a member of this trip");
            case 404 -> new TripPlannerException(HttpStatus.NOT_FOUND, code, notFoundMessage(detail));
            case 409 -> new TripPlannerException(HttpStatus.CONFLICT, code,
                    orDefault(detail, "The trip changed meanwhile. Reload it and try again"));
            case 413 -> new TripPlannerException(HttpStatus.valueOf(413), code,
                    orDefault(detail, "The upload is too large"));
            // FastAPI schema errors carry a list, not text: only pass on plain-text details.
            case 422 -> new TripPlannerException(HttpStatus.valueOf(422), code,
                    orDefault(detail, "The trip planner rejected the request"));
            case 429 -> new TripPlannerException(HttpStatus.TOO_MANY_REQUESTS, code,
                    orDefault(detail, "Too many requests. Try again later"));
            case 503 -> new TripPlannerException(HttpStatus.SERVICE_UNAVAILABLE, code, unavailableMessage(detail));
            default -> new TripPlannerException(HttpStatus.BAD_GATEWAY, code,
                    "The trip planner could not handle the request. Try again");
        };
    }

    /** The text of {@code detail}, cleaned and shortened; null when absent or not text. */
    static String detail(String body) {

        if (body == null || body.isBlank()) {
            return null;
        }

        try {
            JsonNode detail = JsonMapper.shared().readTree(body).path("detail");

            if (!detail.isString()) {
                return null;
            }

            String text = detail.asString()
                    .replaceAll("\\p{Cntrl}", " ")
                    .strip();

            if (text.isEmpty()) {
                return null;
            }

            String shortened = TripInputRules.truncate(text, MAX_DETAIL_LENGTH);

            return shortened.length() < text.length() ? shortened + "…" : text;

        } catch (JacksonException exception) {
            return null;
        }
    }

    private static String notFoundMessage(String detail) {

        if (detail == null) {
            return "Not found";
        }

        return switch (detail) {
            case "unknown trip" -> "Trip not found";
            case "unknown event" -> "The trip planner does not have this event yet";
            case "unknown version" -> "Trip version not found";
            case "unknown item" -> "Trip item not found";
            case "unknown decision" -> "Group decision not found";
            default -> "Not found";
        };
    }

    private static String unavailableMessage(String detail) {

        // "no catalog for Chennai: run python -m trip_planner.catalog Chennai" -> city only.
        if (detail != null && detail.startsWith(NO_CATALOG_PREFIX)) {

            int end = detail.indexOf(':');
            String city = (end > 0 ? detail.substring(NO_CATALOG_PREFIX.length(), end) : "").strip();

            if (!city.isEmpty() && city.length() <= 80) {
                return "Trip planning is not available in " + city + " yet";
            }
        }

        return UNAVAILABLE;
    }

    private static String orDefault(String detail, String fallback) {
        return detail == null ? fallback : detail;
    }
}
