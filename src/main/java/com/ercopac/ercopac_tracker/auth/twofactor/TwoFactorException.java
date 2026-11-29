package com.ercopac.ercopac_tracker.auth.twofactor;

import org.springframework.http.HttpStatus;

/**
 * A refused verify or resend. The code is stable and language-independent so the frontend can
 * translate it; username is kept server-side so a wrong code can count as a failed login.
 */
public class TwoFactorException extends RuntimeException {

    public enum Reason {
        INVALID_CHALLENGE(HttpStatus.UNAUTHORIZED, "This sign-in request is no longer valid. Please sign in again."),
        CHALLENGE_EXPIRED(HttpStatus.GONE, "The verification code has expired. Please sign in again."),
        INVALID_CODE(HttpStatus.BAD_REQUEST, "The verification code is incorrect."),
        TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many incorrect codes. Please sign in again."),
        RESEND_TOO_SOON(HttpStatus.TOO_MANY_REQUESTS, "Please wait before requesting a new code."),
        TOO_MANY_RESENDS(HttpStatus.TOO_MANY_REQUESTS, "Too many codes requested. Please sign in again."),
        TOO_MANY_CHALLENGES(HttpStatus.TOO_MANY_REQUESTS, "Too many verification codes requested. Please try again later.");

        private final HttpStatus status;
        private final String message;

        Reason(HttpStatus status, String message) {
            this.status = status;
            this.message = message;
        }

        public HttpStatus getStatus() { return status; }
        public String getMessage() { return message; }
    }

    private final Reason reason;
    private final String username;
    private final Integer attemptsRemaining;
    private final Long retryAfterSeconds;

    public TwoFactorException(Reason reason) {
        this(reason, null, null, null);
    }

    public TwoFactorException(Reason reason, String username, Integer attemptsRemaining, Long retryAfterSeconds) {
        super(reason.getMessage());
        this.reason = reason;
        this.username = username;
        this.attemptsRemaining = attemptsRemaining;
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public Reason getReason() { return reason; }
    public HttpStatus getStatus() { return reason.getStatus(); }
    public String getUsername() { return username; }
    public Integer getAttemptsRemaining() { return attemptsRemaining; }
    public Long getRetryAfterSeconds() { return retryAfterSeconds; }

    /** True when the user typed a wrong code: these count as failed logins. */
    public boolean isWrongCode() {
        return reason == Reason.INVALID_CODE || reason == Reason.TOO_MANY_ATTEMPTS;
    }
}
