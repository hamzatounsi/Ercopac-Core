package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorChallengeResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorResendRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorVerifyRequest;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequestRepository;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetStatus;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService.IssuedDevice;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorService;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorService.IssuedChallenge;
import com.ercopac.ercopac_tracker.organisation.domain.OrganisationStatus;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Sign-in: password check, then either a JWT (trusted browser) or an e-mail code challenge.
 * A JWT is only ever issued by {@link #login} for a trusted browser or by {@link #verifyTwoFactor}.
 */
@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    private final AuthenticationManager authManager;
    private final JwtService jwtService;
    private final UserRepository userRepository;
    private final PasswordResetRequestRepository passwordResetRequestRepository;
    private final LoginAttemptService loginAttemptService;
    private final TwoFactorService twoFactorService;
    private final TrustedDeviceService trustedDeviceService;
    private final TwoFactorCodeSender codeSender;
    private final StagingTwoFactorBypass stagingTwoFactorBypass;

    public AuthService(
            AuthenticationManager authManager,
            JwtService jwtService,
            UserRepository userRepository,
            PasswordResetRequestRepository passwordResetRequestRepository,
            LoginAttemptService loginAttemptService,
            TwoFactorService twoFactorService,
            TrustedDeviceService trustedDeviceService,
            TwoFactorCodeSender codeSender,
            StagingTwoFactorBypass stagingTwoFactorBypass
    ) {
        this.authManager = authManager;
        this.jwtService = jwtService;
        this.userRepository = userRepository;
        this.passwordResetRequestRepository = passwordResetRequestRepository;
        this.loginAttemptService = loginAttemptService;
        this.twoFactorService = twoFactorService;
        this.trustedDeviceService = trustedDeviceService;
        this.codeSender = codeSender;
        this.stagingTwoFactorBypass = stagingTwoFactorBypass;
    }

    /** The response, plus the device the controller must store in the cookie (verify only). */
    public record LoginResult(LoginResponse response, IssuedDevice trustedDevice) {}

    public LoginResult login(LoginRequest req, LoginClient client, String deviceToken) {
        String username = req == null || req.username() == null ? "" : req.username().trim();
        String password = req == null ? "" : req.password();

        loginAttemptService.assertNotLocked(username);
        AppUser candidateUser = userRepository.findByEmailIgnoreCase(username).orElse(null);

        try {
            authManager.authenticate(new UsernamePasswordAuthenticationToken(username, password));
        } catch (AuthenticationException ex) {
            loginAttemptService.recordFailure(username, client.ipAddress(), maxFailedAttempts(candidateUser));
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password.");
        }

        AppUser user = userRepository.findByEmailIgnoreCase(username)
                .orElseThrow(() -> new AuthenticationCredentialsNotFoundException("Authenticated user not found"));

        // The session generation read before the password check must still be the committed one:
        // a password reset committed in between must not yield a token or code for the new generation
        long authVersion = candidateUser == null ? -1 : candidateUser.getAuthVersion();
        if (!isCurrentAuthVersion(user.getId(), authVersion)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password.");
        }

        validateAccountCanLogin(user);

        // Password reset flows hand out no JWT, so they stay before the e-mail code step
        if (passwordResetRequestRepository.existsByUser_IdAndStatus(user.getId(), PasswordResetStatus.PENDING)) {
            loginAttemptService.recordSuccess(username, client.ipAddress());
            return new LoginResult(resetResponse(user, "PENDING", null,
                    "Password reset request is waiting for admin approval."), null);
        }

        if (passwordResetRequestRepository.existsByUser_IdAndStatus(user.getId(), PasswordResetStatus.APPROVED)) {
            String resetToken = passwordResetRequestRepository
                    .findFirstByUser_EmailIgnoreCaseAndStatusOrderByApprovedAtDesc(user.getEmail(), PasswordResetStatus.APPROVED)
                    .filter(request -> request.getTokenExpiresAt() != null
                            && request.getTokenExpiresAt().isAfter(LocalDateTime.now()))
                    .map(request -> request.getToken())
                    .orElse(null);

            if (resetToken != null) {
                loginAttemptService.recordSuccess(username, client.ipAddress());
                return new LoginResult(resetResponse(user, "APPROVED", resetToken,
                        "Password reset approved. Please set a new password."), null);
            }
        }

        if (trustedDeviceService.isTrusted(deviceToken, user)) {
            loginAttemptService.recordSuccess(username, client.ipAddress());
            return new LoginResult(tokenResponse(user, authVersion), null);
        }

        // Staging only (never production, see StagingTwoFactorBypass): skip the e-mail code. Everything
        // above still applied; the token carries the checked generation, so a reset revokes it.
        if (stagingTwoFactorBypass.isActive()) {
            loginAttemptService.recordSuccess(username, client.ipAddress());
            log.info("Staging 2FA bypass: signed in userId={} without an e-mail code", user.getId());
            return new LoginResult(tokenResponse(user, authVersion), null);
        }

        // Untrusted browser: the password alone is not a successful login, so the failure
        // counter is only cleared once the code is verified
        IssuedChallenge challenge = twoFactorService.issue(user, authVersion, client.ipAddress(), client.userAgent());
        sendCode(challenge, client);
        return new LoginResult(challengeResponse(user, challenge), null);
    }

    public LoginResult verifyTwoFactor(TwoFactorVerifyRequest req, LoginClient client) {
        TwoFactorService.VerifiedChallenge verified;
        try {
            verified = twoFactorService.verifyChallenge(req == null ? null : req.challengeId(), req == null ? null : req.code());
        } catch (TwoFactorException ex) {
            if (ex.isWrongCode() && ex.getUsername() != null) {
                // May itself throw LoginTemporarilyLockedException once the limit is reached
                AppUser user = userRepository.findByEmailIgnoreCase(ex.getUsername()).orElse(null);
                loginAttemptService.recordFailure(ex.getUsername(), client.ipAddress(), maxFailedAttempts(user));
            }
            throw ex;
        }

        // Re-read the account: it may have been locked or deactivated while the code was pending
        AppUser user = userRepository.findById(verified.user().getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password."));
        loginAttemptService.assertNotLocked(user.getEmail());
        validateAccountCanLogin(user);

        // A password change after the code was sent voids it (TwoFactorService checks the same
        // thing; this re-check covers a change committed after that check)
        if (!isCurrentAuthVersion(user.getId(), verified.authVersion())) {
            throw new TwoFactorException(TwoFactorException.Reason.INVALID_CHALLENGE);
        }

        IssuedDevice device = trustedDeviceService.trust(user, client.ipAddress(), client.userAgent());
        loginAttemptService.recordSuccess(user.getEmail(), client.ipAddress());
        return new LoginResult(tokenResponse(user, verified.authVersion()), device);
    }

    public TwoFactorChallengeResponse resendTwoFactorCode(TwoFactorResendRequest req, LoginClient client) {
        IssuedChallenge challenge = twoFactorService.resend(req == null ? null : req.challengeId());
        sendCode(challenge, client);
        return new TwoFactorChallengeResponse(
                maskEmail(challenge.user().getEmail()),
                secondsUntil(challenge.expiresAt()),
                secondsUntil(challenge.resendAvailableAt())
        );
    }

    private void sendCode(IssuedChallenge challenge, LoginClient client) {
        try {
            codeSender.sendCode(challenge.user(), challenge.code(),
                    Duration.between(Instant.now(), challenge.expiresAt()),
                    client.ipAddress(), client.userAgent());
        } catch (RuntimeException ex) {
            log.error("Sign-in code could not be sent to userId={}", challenge.user().getId(), ex);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The verification code could not be sent. Please try again later.");
        }
    }

    /** Compares with the committed column, never with a possibly stale entity. */
    private boolean isCurrentAuthVersion(Long userId, long authVersion) {
        return authVersion >= 0 && userRepository.findAuthVersionById(userId)
                .map(current -> current == authVersion)
                .orElse(false);
    }

    private LoginResponse tokenResponse(AppUser user, long authVersion) {
        Long organisationId = user.getOrganisation() != null ? user.getOrganisation().getId() : null;
        String organisationCode = user.getOrganisation() != null ? user.getOrganisation().getCode() : null;
        String organisationName = user.getOrganisation() != null ? user.getOrganisation().getName() : null;

        String token = jwtService.generateToken(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                roleNames(user),
                organisationId,
                organisationName,
                user.getUserType().name(),
                authVersion,
                sessionDurationMillis(user)
        );

        return new LoginResponse(token, user.getId(), user.getEmail(), roleNames(user),
                organisationId, organisationCode, organisationName,
                false, null, null, null,
                false, null, null, null, null);
    }

    private LoginResponse resetResponse(AppUser user, String resetStatus, String resetToken, String message) {
        return new LoginResponse(null, user.getId(), user.getEmail(), roleNames(user),
                null, null, null,
                true, resetStatus, resetToken, message,
                false, null, null, null, null);
    }

    // Deliberately no roles or organisation: nothing about the account is revealed before the code
    private LoginResponse challengeResponse(AppUser user, IssuedChallenge challenge) {
        return new LoginResponse(null, null, null, List.of(),
                null, null, null,
                false, null, null, "A verification code has been sent to your e-mail address.",
                true, challenge.challengeId(), maskEmail(user.getEmail()),
                secondsUntil(challenge.expiresAt()), secondsUntil(challenge.resendAvailableAt()));
    }

    /** "sara@example.com" becomes "s***@example.com". */
    static String maskEmail(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }

    private static long secondsUntil(Instant instant) {
        return Math.max(0, Duration.between(Instant.now(), instant).toSeconds());
    }

    private static int maxFailedAttempts(AppUser user) {
        return user != null && user.getOrganisation() != null
                ? user.getOrganisation().getMaxFailedLogins()
                : 5;
    }

    private List<String> roleNames(AppUser user) {
        return user.getRoles().stream().map(Enum::name).sorted().toList();
    }

    private long sessionDurationMillis(AppUser user) {
        String configured = user.getOrganisation() == null
                ? null
                : user.getOrganisation().getSessionTimeout();

        return switch (configured == null ? "4_HOURS" : configured.trim().toUpperCase()) {
            case "1_HOUR" -> 60 * 60 * 1000L;
            case "8_HOURS" -> 8 * 60 * 60 * 1000L;
            case "12_HOURS" -> 12 * 60 * 60 * 1000L;
            default -> 4 * 60 * 60 * 1000L;
        };
    }

    private void validateAccountCanLogin(AppUser user) {
        if (!user.isActive()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied for this account.");
        }

        if (user.getOrganisation() != null
                && (!user.getOrganisation().isActive()
                || user.getOrganisation().getStatus() == OrganisationStatus.SUSPENDED)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access denied for this account.");
        }
    }
}
