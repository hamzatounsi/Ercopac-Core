package com.ercopac.ercopac_tracker.config;

import com.ercopac.ercopac_tracker.customer.service.CustomerConflictException;
import com.ercopac.ercopac_tracker.auth.LoginTemporarilyLockedException;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import com.ercopac.ercopac_tracker.ticketing.service.TicketConflictException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgumentException(IllegalArgumentException ex) {
        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("error", "Bad Request");
        body.put("code", "BAD_REQUEST");
        body.put("message", ex.getMessage());
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationException(MethodArgumentNotValidException ex) {
        var firstError = ex.getBindingResult().getFieldErrors().stream().findFirst();
        String message = firstError
                .map(error -> error.getField() + " " + error.getDefaultMessage())
                .orElse("Validation error");

        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", LocalDateTime.now());
        body.put("status", HttpStatus.BAD_REQUEST.value());
        body.put("error", "Validation Error");
        body.put("code", "VALIDATION_ERROR");
        firstError.ifPresent(error -> body.put("field", error.getField()));
        body.put("message", message);
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, Object>> handleConstraintViolation(ConstraintViolationException ex) {
        String message = ex.getConstraintViolations().stream()
                .findFirst()
                .map(violation -> violation.getMessage())
                .orElse("Validation error");
        return ResponseEntity.badRequest().body(errorBody(HttpStatus.BAD_REQUEST, message));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableMessage(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest()
                .body(errorBody(HttpStatus.BAD_REQUEST, "The request body is invalid."));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, Object>> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(errorBody(HttpStatus.CONFLICT, "The requested change conflicts with existing data."));
    }

    @ExceptionHandler(TicketConflictException.class)
    public ResponseEntity<Map<String, Object>> handleTicketConflict(TicketConflictException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(errorBody(HttpStatus.CONFLICT, ex.getMessage()));
    }

    @ExceptionHandler(com.ercopac.ercopac_tracker.ticketing.service.TicketStatusInUseException.class)
    public ResponseEntity<Map<String, Object>> handleTicketStatusInUse(com.ercopac.ercopac_tracker.ticketing.service.TicketStatusInUseException ex) {
        Map<String, Object> body = errorBody(HttpStatus.CONFLICT, ex.getMessage());
        body.put("code", "STATUS_IN_USE");
        body.put("ticketCount", ex.getTicketCount());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(CustomerConflictException.class)
    public ResponseEntity<Map<String, Object>> handleCustomerConflict(CustomerConflictException ex) {
        Map<String, Object> body = errorBody(HttpStatus.CONFLICT, ex.getMessage());
        body.put("code", ex.getCode());
        if (ex.getReferences() != null) {
            Map<String, Object> references = new HashMap<>();
            references.put("projects", ex.getReferences().projects());
            references.put("tickets", ex.getReferences().tickets());
            references.put("ticketingRecords", ex.getReferences().ticketingRecords());
            references.put("total", ex.getReferences().total());
            body.put("references", references);
        }
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body);
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleAccessDenied(AccessDeniedException ex) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(errorBody(HttpStatus.FORBIDDEN, "You do not have permission to access this resource."));
    }

    @ExceptionHandler(LoginTemporarilyLockedException.class)
    public ResponseEntity<Map<String, Object>> handleLoginTemporarilyLocked(LoginTemporarilyLockedException ex) {
        Map<String, Object> body = errorBody(
                HttpStatus.TOO_MANY_REQUESTS,
                "Too many failed login attempts. Please try again later."
        );
        body.put("lockedUntil", ex.getLockedUntil());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(body);
    }

    /** code is TWO_FACTOR_<reason> (e.g. TWO_FACTOR_INVALID_CODE) so the login page can translate it. */
    @ExceptionHandler(TwoFactorException.class)
    public ResponseEntity<Map<String, Object>> handleTwoFactor(TwoFactorException ex) {
        Map<String, Object> body = errorBody(ex.getStatus(), ex.getMessage());
        body.put("code", "TWO_FACTOR_" + ex.getReason().name());
        if (ex.getAttemptsRemaining() != null) {
            body.put("attemptsRemaining", ex.getAttemptsRemaining());
        }

        ResponseEntity.BodyBuilder response = ResponseEntity.status(ex.getStatus());
        if (ex.getRetryAfterSeconds() != null) {
            body.put("retryAfterSeconds", ex.getRetryAfterSeconds());
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()));
        }
        return response.body(body);
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<Map<String, Object>> handleAuthenticationException(AuthenticationException ex) {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(errorBody(HttpStatus.UNAUTHORIZED, "Invalid username or password."));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> handleResponseStatusException(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        String message = status == HttpStatus.UNAUTHORIZED
                ? "Invalid username or password."
                : ex.getReason();

        return ResponseEntity.status(status).body(errorBody(status, message));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleUnexpectedException(Exception ex) {
        log.error("Unhandled API exception", ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(errorBody(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred."));
    }

    private Map<String, Object> errorBody(HttpStatus status, String message) {
        Map<String, Object> body = new HashMap<>();
        body.put("timestamp", Instant.now());
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("code", errorCode(status));
        body.put("message", message == null || message.isBlank() ? status.getReasonPhrase() : message);
        return body;
    }

    /** Stable, language-independent code: the frontend translates it (errors.<CODE>) instead of showing the English message. */
    static String errorCode(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "BAD_REQUEST";
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "CONFLICT";
            case PAYLOAD_TOO_LARGE -> "PAYLOAD_TOO_LARGE";
            case TOO_MANY_REQUESTS -> "TOO_MANY_REQUESTS";
            case SERVICE_UNAVAILABLE -> "SERVICE_UNAVAILABLE";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : status.name();
        };
    }
}
