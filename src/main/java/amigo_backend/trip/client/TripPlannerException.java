package amigo_backend.trip.client;

import amigo_backend.common.exception.ApiException;
import lombok.Getter;
import org.springframework.http.HttpStatus;

/**
 * A call to the ML trip planner failed. Carries the status to return to the
 * app (rendered by ApiExceptionHandler) and a short code for the logs, e.g.
 * ML_HTTP_409 or ML_TIMEOUT.
 */
@Getter
public class TripPlannerException extends ApiException {

    private final String errorCode;

    public TripPlannerException(HttpStatus status, String errorCode, String message) {
        super(status, message);
        this.errorCode = errorCode;
    }
}
