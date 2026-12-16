package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequestRepository;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetStatus;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorChallengeRepository;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;

/**
 * The one place that changes a password or ends a user's sessions. Callers validate the password
 * policy first; everything here runs in the caller's transaction, so the new hash and the
 * revocation commit (or roll back) together.
 */
@Service
public class AccountCredentialService {

    private static final Logger log = LoggerFactory.getLogger(AccountCredentialService.class);

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TrustedDeviceService trustedDeviceService;
    private final TwoFactorChallengeRepository challengeRepository;
    private final PasswordResetRequestRepository passwordResetRequestRepository;
    private final ApplicationEventPublisher events;

    public AccountCredentialService(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            TrustedDeviceService trustedDeviceService,
            TwoFactorChallengeRepository challengeRepository,
            PasswordResetRequestRepository passwordResetRequestRepository,
            ApplicationEventPublisher events
    ) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.trustedDeviceService = trustedDeviceService;
        this.challengeRepository = challengeRepository;
        this.passwordResetRequestRepository = passwordResetRequestRepository;
        this.events = events;
    }

    /**
     * Stores the new password exactly as typed (never trimmed), then ends every session of the
     * user: issued JWTs, trusted browsers, open e-mail code challenges and other outstanding
     * reset requests.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changePassword(AppUser user, String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            throw new IllegalArgumentException("Password is required");
        }
        user.setPasswordHash(passwordEncoder.encode(rawPassword));
        userRepository.save(user);
        revokeAllSessions(user.getId());
        passwordResetRequestRepository.expireOpenRequestsOfUser(user.getId(), PasswordResetStatus.EXPIRED,
                List.of(PasswordResetStatus.PENDING, PasswordResetStatus.APPROVED));
    }

    /**
     * Ends every session of the user without touching the password (deactivation). JWTs issued
     * before stop authenticating on their next request; open ticket WebSockets are closed after commit.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void revokeAllSessions(Long userId) {
        // Flushes pending changes of the user first, then increments in one locking UPDATE
        userRepository.incrementAuthVersion(userId);
        trustedDeviceService.revokeAll(userId);
        challengeRepository.consumeOpenChallengesOfUser(userId, Instant.now());
        events.publishEvent(new UserSessionsRevokedEvent(userId));
        log.info("Revoked all sessions for userId={}", userId);
    }

    /** Published inside the transaction that revoked the sessions; listeners act after commit. */
    public record UserSessionsRevokedEvent(Long userId) {}
}
