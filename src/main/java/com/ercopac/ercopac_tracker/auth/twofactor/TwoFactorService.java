package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException.Reason;
import com.ercopac.ercopac_tracker.user.AppUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * E-mail code challenges for sign-ins from untrusted browsers. This class only manages the
 * challenge state; it returns the plain code to the caller, which sends it, and never stores it.
 *
 * Refusals are thrown as {@link TwoFactorException} without rolling back, so a wrong code still
 * increments the attempt counter.
 */
@Service
public class TwoFactorService {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorService.class);
    private static final int MAX_USER_AGENT_LENGTH = 255;

    private final TwoFactorChallengeRepository repository;
    private final Clock clock;
    private final byte[] codeKey;
    private final Duration codeTtl;
    private final int maxAttempts;
    private final Duration resendCooldown;
    private final int maxSends;
    private final int maxChallengesPerHour;

    @Autowired
    public TwoFactorService(
            TwoFactorChallengeRepository repository,
            Environment environment,
            @Value("${auth.two-factor.secret:}") String secret,
            @Value("${jwt.secret}") String jwtSecret,
            @Value("${auth.two-factor.code-ttl-minutes:10}") long codeTtlMinutes,
            @Value("${auth.two-factor.max-attempts:5}") int maxAttempts,
            @Value("${auth.two-factor.resend-cooldown-seconds:60}") long resendCooldownSeconds,
            @Value("${auth.two-factor.max-sends:5}") int maxSends,
            @Value("${auth.two-factor.max-challenges-per-hour:5}") int maxChallengesPerHour
    ) {
        this(repository, Clock.systemUTC(),
                resolveSecret(secret, jwtSecret, environment.acceptsProfiles(Profiles.of("dev"))),
                Duration.ofMinutes(codeTtlMinutes), maxAttempts, Duration.ofSeconds(resendCooldownSeconds),
                maxSends, maxChallengesPerHour);
    }

    /**
     * TWO_FACTOR_SECRET is required everywhere except the dev profile, which may reuse jwt.secret so
     * a local checkout starts without extra setup. The length is checked by the constructor below.
     */
    static String resolveSecret(String secret, String jwtSecret, boolean devProfile) {
        if (secret != null && !secret.isBlank()) {
            return secret;
        }
        if (devProfile) {
            log.warn("auth.two-factor.secret is not set; the dev profile falls back to jwt.secret");
            return jwtSecret;
        }
        throw new IllegalStateException(
                "TWO_FACTOR_SECRET (auth.two-factor.secret) must be set to at least 32 bytes outside the dev profile");
    }

    TwoFactorService(
            TwoFactorChallengeRepository repository,
            Clock clock,
            String secret,
            Duration codeTtl,
            int maxAttempts,
            Duration resendCooldown,
            int maxSends,
            int maxChallengesPerHour
    ) {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalStateException("TWO_FACTOR_SECRET (auth.two-factor.secret) must be at least 32 bytes");
        }
        this.repository = repository;
        this.clock = clock;
        this.codeKey = secret.getBytes(StandardCharsets.UTF_8);
        this.codeTtl = codeTtl.isNegative() || codeTtl.isZero() ? Duration.ofMinutes(10) : codeTtl;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.resendCooldown = resendCooldown.isNegative() ? Duration.ZERO : resendCooldown;
        this.maxSends = Math.max(1, maxSends);
        this.maxChallengesPerHour = Math.max(1, maxChallengesPerHour);
    }

    /** Code that has just been generated, with the opaque id the browser must send back. */
    public record IssuedChallenge(
            String challengeId,
            String code,
            AppUser user,
            Instant expiresAt,
            Instant resendAvailableAt
    ) {}

    /** The challenge's user, and the users.auth_version its password check was made against. */
    public record VerifiedChallenge(AppUser user, long authVersion) {}

    @Transactional(noRollbackFor = TwoFactorException.class)
    public IssuedChallenge issue(AppUser user, String ipAddress, String userAgent) {
        return issue(user, user.getAuthVersion(), ipAddress, userAgent);
    }

    /** authVersion: the session generation the password was checked against. */
    @Transactional(noRollbackFor = TwoFactorException.class)
    public IssuedChallenge issue(AppUser user, long authVersion, String ipAddress, String userAgent) {
        Instant now = Instant.now(clock);

        long recent = repository.countByUser_IdAndCreatedAtAfter(user.getId(), now.minus(Duration.ofHours(1)));
        if (recent >= maxChallengesPerHour) {
            log.warn("Two-factor challenge limit reached for userId={}", user.getId());
            throw new TwoFactorException(Reason.TOO_MANY_CHALLENGES, user.getEmail(), null, null);
        }

        repository.consumeOpenChallengesOfUser(user.getId(), now);

        String challengeId = TwoFactorTokens.newToken();
        String code = TwoFactorTokens.newCode();

        TwoFactorChallenge challenge = new TwoFactorChallenge();
        challenge.setUser(user);
        challenge.setAuthVersion(authVersion);
        challenge.setChallengeHash(TwoFactorTokens.sha256(challengeId));
        challenge.setCodeHash(codeHash(challenge.getChallengeHash(), code));
        challenge.setExpiresAt(now.plus(codeTtl));
        challenge.setAttemptCount(0);
        challenge.setSendCount(1);
        challenge.setLastSentAt(now);
        challenge.setCreatedAt(now);
        challenge.setIpAddress(truncate(ipAddress, 64));
        challenge.setUserAgent(truncate(userAgent, MAX_USER_AGENT_LENGTH));
        repository.save(challenge);

        return new IssuedChallenge(challengeId, code, user, challenge.getExpiresAt(), now.plus(resendCooldown));
    }

    /** Checks the code and consumes the challenge; returns the user who may now receive a JWT. */
    @Transactional(noRollbackFor = TwoFactorException.class)
    public AppUser verify(String challengeId, String code) {
        return verifyChallenge(challengeId, code).user();
    }

    /**
     * Same as {@link #verify}, with the session generation recorded when the code was issued.
     * Challenges created before that column existed count as generation 0.
     */
    @Transactional(noRollbackFor = TwoFactorException.class)
    public VerifiedChallenge verifyChallenge(String challengeId, String code) {
        Instant now = Instant.now(clock);
        TwoFactorChallenge challenge = openChallenge(challengeId, now);
        String username = challenge.getUser().getEmail();

        String normalisedCode = code == null ? "" : code.trim();
        boolean matches = normalisedCode.matches("\\d{6}")
                && TwoFactorTokens.constantTimeEquals(
                        challenge.getCodeHash(), codeHash(challenge.getChallengeHash(), normalisedCode));

        if (!matches) {
            int attempts = challenge.getAttemptCount() + 1;
            challenge.setAttemptCount(attempts);
            int remaining = Math.max(0, maxAttempts - attempts);
            if (remaining == 0) {
                challenge.setConsumedAt(now);
                repository.save(challenge);
                log.warn("Two-factor challenge closed after {} wrong codes for userId={}", attempts, challenge.getUser().getId());
                throw new TwoFactorException(Reason.TOO_MANY_ATTEMPTS, username, 0, null);
            }
            repository.save(challenge);
            throw new TwoFactorException(Reason.INVALID_CODE, username, remaining, null);
        }

        challenge.setConsumedAt(now);
        repository.save(challenge);
        long authVersion = challenge.getAuthVersion() == null ? 0L : challenge.getAuthVersion();
        if (authVersion != challenge.getUser().getAuthVersion()) {
            // The password changed after this code was sent: it can never sign in
            throw new TwoFactorException(Reason.INVALID_CHALLENGE);
        }
        return new VerifiedChallenge(challenge.getUser(), authVersion);
    }

    /** Replaces the code of an open challenge; the challenge id stays the same. */
    @Transactional(noRollbackFor = TwoFactorException.class)
    public IssuedChallenge resend(String challengeId) {
        Instant now = Instant.now(clock);
        TwoFactorChallenge challenge = openChallenge(challengeId, now);
        String username = challenge.getUser().getEmail();

        Instant resendAvailableAt = challenge.getLastSentAt().plus(resendCooldown);
        if (now.isBefore(resendAvailableAt)) {
            long waitSeconds = Math.max(1, Duration.between(now, resendAvailableAt).toSeconds());
            throw new TwoFactorException(Reason.RESEND_TOO_SOON, username, null, waitSeconds);
        }

        if (challenge.getSendCount() >= maxSends) {
            throw new TwoFactorException(Reason.TOO_MANY_RESENDS, username, null, null);
        }

        // The attempt counter is not reset: a challenge allows maxAttempts wrong codes in total
        String code = TwoFactorTokens.newCode();
        challenge.setCodeHash(codeHash(challenge.getChallengeHash(), code));
        challenge.setExpiresAt(now.plus(codeTtl));
        challenge.setSendCount(challenge.getSendCount() + 1);
        challenge.setLastSentAt(now);
        repository.save(challenge);

        return new IssuedChallenge(challengeId, code, challenge.getUser(), challenge.getExpiresAt(), now.plus(resendCooldown));
    }

    /** Challenges are only useful for minutes; keep a day for audit, then delete them. */
    @Scheduled(cron = "${auth.two-factor.cleanup-cron:0 30 3 * * *}")
    @Transactional
    public void purgeOldChallenges() {
        int deleted = repository.deleteCreatedBefore(Instant.now(clock).minus(Duration.ofDays(1)));
        if (deleted > 0) {
            log.info("Deleted {} old two-factor challenges", deleted);
        }
    }

    private TwoFactorChallenge openChallenge(String challengeId, Instant now) {
        if (challengeId == null || challengeId.isBlank()) {
            throw new TwoFactorException(Reason.INVALID_CHALLENGE);
        }

        TwoFactorChallenge challenge = repository.findForUpdateByChallengeHash(TwoFactorTokens.sha256(challengeId.trim()))
                .orElseThrow(() -> new TwoFactorException(Reason.INVALID_CHALLENGE));

        if (challenge.getConsumedAt() != null) {
            throw new TwoFactorException(Reason.INVALID_CHALLENGE);
        }

        if (!challenge.getExpiresAt().isAfter(now)) {
            challenge.setConsumedAt(now);
            repository.save(challenge);
            throw new TwoFactorException(Reason.CHALLENGE_EXPIRED, challenge.getUser().getEmail(), null, null);
        }

        if (challenge.getAttemptCount() >= maxAttempts) {
            throw new TwoFactorException(Reason.TOO_MANY_ATTEMPTS, challenge.getUser().getEmail(), 0, null);
        }

        return challenge;
    }

    // The challenge hash salts the code, so the same code in two challenges has different hashes
    private String codeHash(String challengeHash, String code) {
        return TwoFactorTokens.hmac(codeKey, challengeHash + ":" + code);
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
