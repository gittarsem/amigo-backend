package amigo_backend.common.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class ApiExceptionHandlerTest {

    private final ApiExceptionHandler handler = new ApiExceptionHandler();

    @Test
    void anUploadOverTheMultipartLimitIs413Json() {

        ResponseEntity<ApiExceptionHandler.ApiErrorResponse> response =
                handler.handleUnexpectedError(new MaxUploadSizeExceededException(10L * 1024 * 1024));

        assertThat(response.getStatusCode().value()).isEqualTo(413);
        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().status()).isEqualTo(413);
    }

    @Test
    void aClientThatWentAwayIsNotAnError() {

        assertThat(handler.handleUnexpectedError(
                new AsyncRequestNotUsableException("Response not usable after response errors."))).isNull();
        assertThat(handler.handleUnexpectedError(new IOException("Broken pipe"))).isNull();
    }

    @Test
    void errorsAreJsonWhateverTheClientAskedFor() {

        ResponseEntity<ApiExceptionHandler.ApiErrorResponse> response =
                handler.handleApiException(ApiException.forbidden("You are not a member of this trip"));

        assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(response.getBody().message()).isEqualTo("You are not a member of this trip");
    }

    @Test
    void unexpectedErrorsStay500() {

        ResponseEntity<ApiExceptionHandler.ApiErrorResponse> response =
                handler.handleUnexpectedError(new IllegalStateException("boom"));

        assertThat(response.getStatusCode().value()).isEqualTo(500);
        assertThat(response.getBody().message()).isEqualTo("An unexpected error occurred");
    }
}
