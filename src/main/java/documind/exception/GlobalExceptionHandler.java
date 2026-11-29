package documind.exception;

import documind.dto.ApiErrorResponse;

import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;

import org.springframework.security.access.AccessDeniedException;

import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;

import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Instant;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /* ==========================================
       BAD REQUEST
       ========================================== */

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiErrorResponse> handleBadRequest(
            IllegalArgumentException ex
    ) {

        return response(
                HttpStatus.BAD_REQUEST,
                "BAD_REQUEST",
                safeMessage(
                        ex.getMessage(),
                        "Invalid request."
                )
        );
    }

    /* ==========================================
       VALIDATION ERROR
       ========================================== */

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiErrorResponse> handleValidation(
            MethodArgumentNotValidException ex
    ) {

        String message = ex.getBindingResult()
                .getFieldErrors()
                .stream()
                .findFirst()
                .map(error ->
                        error.getField()
                                + ": "
                                + error.getDefaultMessage()
                )
                .orElse("Validation failed.");

        return response(
                HttpStatus.BAD_REQUEST,
                "VALIDATION_ERROR",
                message
        );
    }

    /* ==========================================
       MALFORMED JSON REQUEST
       ========================================== */

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiErrorResponse> handleInvalidJson(
            HttpMessageNotReadableException ex
    ) {

        log.debug("Malformed or unreadable request body.");

        return response(
                HttpStatus.BAD_REQUEST,
                "INVALID_REQUEST_BODY",
                "Request body is missing or contains invalid JSON."
        );
    }

    /* ==========================================
       MISSING REQUEST PARAMETER
       ========================================== */

    @ExceptionHandler(
            MissingServletRequestParameterException.class
    )
    public ResponseEntity<ApiErrorResponse> handleMissingParameter(
            MissingServletRequestParameterException ex
    ) {

        return response(
                HttpStatus.BAD_REQUEST,
                "MISSING_PARAMETER",
                "Required request parameter is missing: "
                        + ex.getParameterName()
        );
    }

    /* ==========================================
       MISSING MULTIPART FILE OR CHUNK
       ========================================== */

    @ExceptionHandler(
            MissingServletRequestPartException.class
    )
    public ResponseEntity<ApiErrorResponse> handleMissingPart(
            MissingServletRequestPartException ex
    ) {

        return response(
                HttpStatus.BAD_REQUEST,
                "MISSING_FILE_PART",
                "Required multipart part is missing: "
                        + ex.getRequestPartName()
        );
    }

    /* ==========================================
       INVALID PATH OR REQUEST PARAMETER TYPE

       Example:
       /uploads/{id}/chunks/abc
       ========================================== */

    @ExceptionHandler(
            MethodArgumentTypeMismatchException.class
    )
    public ResponseEntity<ApiErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex
    ) {

        return response(
                HttpStatus.BAD_REQUEST,
                "INVALID_PARAMETER_TYPE",
                "Invalid value for parameter: "
                        + ex.getName()
        );
    }

    /* ==========================================
       ACCESS DENIED

       Authentication failures occurring inside
       the security filter chain remain handled
       by Spring Security.
       ========================================== */

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiErrorResponse> handleAccessDenied(
            AccessDeniedException ex
    ) {

        log.debug("Access denied for protected resource.");

        return response(
                HttpStatus.FORBIDDEN,
                "FORBIDDEN",
                "You do not have permission to access this resource."
        );
    }

    /* ==========================================
       MULTIPART FILE SIZE LIMIT

       Legacy file limit: 25 MB
       Request limit: 60 MB

       Large documents use the separate
       chunked upload workflow.
       ========================================== */

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiErrorResponse> handleUploadSize(
            MaxUploadSizeExceededException ex
    ) {

        return response(
                HttpStatus.PAYLOAD_TOO_LARGE,
                "FILE_TOO_LARGE",
                "Maximum multipart file size is 25MB "
                        + "and request size is 60MB. "
                        + "Use chunked upload for larger PDFs."
        );
    }

    /* ==========================================
       EXPLICIT HTTP STATUS EXCEPTION
       ========================================== */

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiErrorResponse> handleResponseStatus(
            ResponseStatusException ex
    ) {

        HttpStatusCode status = ex.getStatusCode();

        int statusCode = status.value();

        String error = switch (statusCode) {

            case 400 -> "BAD_REQUEST";

            case 401 -> "UNAUTHORIZED";

            case 403 -> "FORBIDDEN";

            case 404 -> "NOT_FOUND";

            case 405 -> "METHOD_NOT_ALLOWED";

            case 408 -> "REQUEST_TIMEOUT";

            case 409 -> "CONFLICT";

            case 410 -> "RESOURCE_EXPIRED";

            case 413 -> "FILE_TOO_LARGE";

            case 415 -> "UNSUPPORTED_MEDIA_TYPE";

            case 422 -> "UNPROCESSABLE_ENTITY";

            case 429 -> "RATE_LIMIT_EXCEEDED";

            case 500 -> "INTERNAL_SERVER_ERROR";

            case 502 -> "UPSTREAM_ERROR";

            case 503 -> "SERVICE_UNAVAILABLE";

            case 504 -> "AI_CONNECTION_ERROR";

            case 507 -> "INSUFFICIENT_STORAGE";

            default -> "HTTP_ERROR";
        };

        String message = switch (statusCode) {

            case 500 ->
                    "An internal processing error occurred.";

            case 502 ->
                    "Unable to complete the upstream request.";

            case 503 ->
                    "Service is temporarily unavailable. "
                            + "Please try again later.";

            case 504 ->
                    "The AI service request timed out. "
                            + "Please try again.";

            case 507 ->
                    "Insufficient server storage space. "
                            + "Please try again later.";

            default -> status.is5xxServerError()

                    ? "An internal processing error occurred."

                    : safeMessage(
                            ex.getReason(),
                            "Unable to complete the request."
                    );
        };

        if (status.is5xxServerError()) {

            log.warn(
                    "HTTP processing failure. Status: {}",
                    statusCode
            );

        } else {

            log.debug(
                    "HTTP request rejected. Status: {}",
                    statusCode
            );
        }

        return ResponseEntity.status(status)

                .headers(ex.getHeaders())

                .header(
                        "Cache-Control",
                        "no-store"
                )

                .body(new ApiErrorResponse(

                        Instant.now().toString(),

                        error,

                        message
                ));
    }

    /* ==========================================
       GEMINI FILES API TIMEOUT

       HttpTimeoutException extends IOException.
       Preserve the dedicated timeout mapping.
       ========================================== */

    @ExceptionHandler(HttpTimeoutException.class)
    public ResponseEntity<ApiErrorResponse> handleHttpTimeout(
            HttpTimeoutException ex
    ) {

        log.warn(
                "Upstream HTTP request timed out. Type: {}",
                ex.getClass().getSimpleName()
        );

        return response(
                HttpStatus.GATEWAY_TIMEOUT,
                "AI_CONNECTION_ERROR",
                "The AI service request timed out. "
                        + "Please try again."
        );
    }

    /* ==========================================
       GEMINI HTTP API ERROR
       ========================================== */

    @ExceptionHandler(RestClientResponseException.class)
    public ResponseEntity<ApiErrorResponse> handleGeminiError(
            RestClientResponseException ex
    ) {

        int status = ex.getStatusCode().value();

        log.warn(
                "Gemini API returned HTTP {}",
                status
        );

        String message = switch (status) {

            case 400 ->
                    "Gemini rejected the request. "
                            + "Check PDF and model configuration.";

            case 401, 403 ->
                    "Gemini API authentication "
                            + "or permission failed.";

            case 404 ->
                    "The requested Gemini model "
                            + "or resource is unavailable.";

            case 429 ->
                    "Gemini quota or rate limit exceeded. "
                            + "Try again later.";

            case 500, 502, 503, 504 ->
                    "Gemini AI is temporarily unavailable.";

            default ->
                    "Unable to complete AI analysis.";
        };

        HttpStatus responseStatus = switch (status) {

            case 429 ->
                    HttpStatus.TOO_MANY_REQUESTS;

            case 503 ->
                    HttpStatus.SERVICE_UNAVAILABLE;

            case 504 ->
                    HttpStatus.GATEWAY_TIMEOUT;

            default ->
                    HttpStatus.BAD_GATEWAY;
        };

        return response(
                responseStatus,
                "GEMINI_API_ERROR",
                message
        );
    }

    /* ==========================================
       GEMINI CONNECTION ERROR
       ========================================== */

    @ExceptionHandler(ResourceAccessException.class)
    public ResponseEntity<ApiErrorResponse> handleConnectionError(
            ResourceAccessException ex
    ) {

        log.warn(
                "Gemini connection failed. Type: {}",
                ex.getClass().getSimpleName()
        );

        return response(
                HttpStatus.GATEWAY_TIMEOUT,
                "AI_CONNECTION_ERROR",
                "Unable to connect to Gemini "
                        + "or request timed out."
        );
    }

    /* ==========================================
       DOCUMENT PROCESSING ERROR

       Generic IOException must not automatically
       be classified as insufficient storage.
       ========================================== */

    @ExceptionHandler(IOException.class)
    public ResponseEntity<ApiErrorResponse> handleIOException(
            IOException ex
    ) {

        log.error(
                "Document processing failed. Type: {}",
                ex.getClass().getSimpleName()
        );

        return response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "DOCUMENT_PROCESSING_ERROR",
                "Unable to process the document "
                        + "or AI response."
        );
    }

    /* ==========================================
       INVALID PROCESSING STATE
       ========================================== */

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiErrorResponse> handleStateError(
            IllegalStateException ex
    ) {

        log.error(
                "Processing state error. Type: {}",
                ex.getClass().getSimpleName()
        );

        return response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "PROCESSING_ERROR",
                "Unable to complete document processing. "
                        + "Please try again."
        );
    }

    /* ==========================================
       STANDARD ERROR RESPONSE
       ========================================== */

    private ResponseEntity<ApiErrorResponse> response(

            HttpStatusCode status,

            String error,

            String message

    ) {

        return ResponseEntity.status(status)

                .header(
                        "Cache-Control",
                        "no-store"
                )

                .body(new ApiErrorResponse(

                        Instant.now().toString(),

                        error,

                        message
                ));
    }

    /* ==========================================
       SAFE MESSAGE FALLBACK
       ========================================== */

    private String safeMessage(

            String message,

            String fallback

    ) {

        if (message == null || message.isBlank()) {

            return fallback;
        }

        return message;
    }
}