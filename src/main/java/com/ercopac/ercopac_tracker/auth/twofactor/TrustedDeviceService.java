package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.user.AppUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/** Browsers that passed the e-mail code. Trust lasts a fixed period after verification. */
@Service
public class TrustedDeviceService {

    private static final Logger log = LoggerFactory.getLogger(TrustedDeviceService.class);

    private final TrustedDeviceRepository repository;
    private final Clock clock;
    private final Duration trustDuration;

    @Autowired
    public TrustedDeviceService(
            TrustedDeviceRepository repository,
            @Value("${auth.two-factor.trusted-device-days:30}") long trustedDeviceDays
    ) {
        this(repository, Clock.systemUTC(), Duration.ofDays(trustedDeviceDays));
    }

    TrustedDeviceService(TrustedDeviceRepository repository, Clock clock, Duration trustDuration) {
        this.repository = repository;
        this.clock = clock;
        this.trustDuration = trustDuration.isNegative() || trustDuration.isZero() ? Duration.ofDays(30) : trustDuration;
    }

    /** Raw token for the cookie; only its hash is stored. */
    public record IssuedDevice(String token, Instant expiresAt, Duration maxAge) {}

    @Transactional
    public IssuedDevice trust(AppUser user, String ipAddress, String userAgent) {
        Instant now = Instant.now(clock);
        String token = TwoFactorTokens.newToken();

        TrustedDevice device = new TrustedDevice();
        device.setUser(user);
        device.setOrganisationId(user.getOrganisation() == null ? null : user.getOrganisation().getId());
        device.setTokenHash(TwoFactorTokens.sha256(token));
        device.setDeviceLabel(truncate(userAgent, 255));
        device.setCreatedAt(now);
        device.setLastUsedAt(now);
        device.setExpiresAt(now.plus(trustDuration));
        device.setCreatedIp(truncate(ipAddress, 64));
        repository.save(device);

        return new IssuedDevice(token, device.getExpiresAt(), trustDuration);
    }

    /** True only for a live token issued to this user. A token of another user never counts. */
    @Transactional
    public boolean isTrusted(String rawToken, AppUser user) {
        if (rawToken == null || rawToken.isBlank() || user == null || user.getId() == null) {
            return false;
        }

        Instant now = Instant.now(clock);
        return repository.findByTokenHash(TwoFactorTokens.sha256(rawToken.trim()))
                .filter(device -> device.getRevokedAt() == null)
                .filter(device -> device.getExpiresAt().isAfter(now))
                .filter(device -> user.getId().equals(device.getUser().getId()))
                .map(device -> {
                    device.setLastUsedAt(now);
                    repository.save(device);
                    return true;
                })
                .orElse(false);
    }

    /** Used on password reset and account deactivation. */
    @Transactional
    public int revokeAll(Long userId) {
        if (userId == null) {
            return 0;
        }
        int revoked = repository.revokeAllOfUser(userId, Instant.now(clock));
        if (revoked > 0) {
            log.info("Revoked {} trusted devices for userId={}", revoked, userId);
        }
        return revoked;
    }

    /** Expired and revoked rows are kept 30 days for audit, then deleted. */
    @Scheduled(cron = "${auth.two-factor.cleanup-cron:0 30 3 * * *}")
    @Transactional
    public void purgeOldDevices() {
        int deleted = repository.deleteExpiredOrRevokedBefore(Instant.now(clock).minus(Duration.ofDays(30)));
        if (deleted > 0) {
            log.info("Deleted {} expired or revoked trusted devices", deleted);
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
