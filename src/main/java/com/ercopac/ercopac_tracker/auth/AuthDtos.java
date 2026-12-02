package com.ercopac.ercopac_tracker.auth;

import java.util.List;

public class AuthDtos {

    public record LoginRequest(String username, String password) {}

    public record LoginResponse(
            String token,
            Long userId,
            String email,
            List<String> roles,
            Long organisationId,
            String organisationCode,
            String organisationName,
            boolean passwordResetRequired,
            String resetStatus,
            String resetToken,
            String message,
            // Sign-in from an untrusted browser: token is null until the e-mail code is verified
            boolean twoFactorRequired,
            String challengeId,
            String maskedEmail,
            Long codeExpiresInSeconds,
            Long resendAvailableInSeconds
    ) {}

    public record TwoFactorVerifyRequest(String challengeId, String code) {}

    public record TwoFactorResendRequest(String challengeId) {}

    public record TwoFactorChallengeResponse(
            String maskedEmail,
            long codeExpiresInSeconds,
            long resendAvailableInSeconds
    ) {}

    public record ForgotPasswordRequest(String email) {}

    public record MessageResponse(String message) {}

    public record ResetPasswordRequest(String token, String newPassword) {}

    public record PasswordResetDecisionRequest(String note) {}

    public record CheckApprovedResetRequest(String email) {}

    public record CheckApprovedResetResponse(
            boolean approved,
            String token,
            String message
    ) {}
}
