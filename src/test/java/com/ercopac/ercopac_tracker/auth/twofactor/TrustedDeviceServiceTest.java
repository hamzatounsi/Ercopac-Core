package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService.IssuedDevice;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TrustedDeviceServiceTest {

    private static final Instant START = Instant.parse("2026-11-28T10:00:00Z");

    @Mock TrustedDeviceRepository repository;

    private MutableClock clock;
    private TrustedDeviceService service;
    private AppUser sara;
    private AppUser omar;
    private final Map<String, TrustedDevice> stored = new HashMap<>();

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        service = new TrustedDeviceService(repository, clock, Duration.ofDays(30));

        Organisation organisation = new Organisation();
        ReflectionTestUtils.setField(organisation, "id", 11L);
        sara = new AppUser("Sara Ben Ali", "sara@example.com", "hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(sara, "id", 7L);
        sara.setOrganisation(organisation);
        omar = new AppUser("Omar Haddad", "omar@example.com", "hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(omar, "id", 8L);

        lenient().when(repository.save(any(TrustedDevice.class))).thenAnswer(inv -> {
            TrustedDevice device = inv.getArgument(0);
            stored.put(device.getTokenHash(), device);
            return device;
        });
        lenient().when(repository.findByTokenHash(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(stored.get(inv.<String>getArgument(0))));
    }

    @Test
    void trustStoresOnlyTheHashWithAFixedThirtyDayExpiry() {
        IssuedDevice issued = service.trust(sara, "10.0.0.1", "Chrome on Windows");

        ArgumentCaptor<TrustedDevice> saved = ArgumentCaptor.forClass(TrustedDevice.class);
        verify(repository).save(saved.capture());
        TrustedDevice device = saved.getValue();
        assertThat(device.getTokenHash()).isEqualTo(TwoFactorTokens.sha256(issued.token()));
        assertThat(device.getTokenHash()).isNotEqualTo(issued.token());
        assertThat(device.getExpiresAt()).isEqualTo(START.plus(Duration.ofDays(30)));
        assertThat(device.getOrganisationId()).isEqualTo(11L);
        assertThat(device.getDeviceLabel()).isEqualTo("Chrome on Windows");
        assertThat(device.getCreatedIp()).isEqualTo("10.0.0.1");
        assertThat(issued.expiresAt()).isEqualTo(device.getExpiresAt());
        assertThat(issued.maxAge()).isEqualTo(Duration.ofDays(30));
    }

    @Test
    void platformOwnerWithoutOrganisationCanBeTrusted() {
        service.trust(omar, null, null);

        assertThat(stored.values().iterator().next().getOrganisationId()).isNull();
    }

    @Test
    void ownLiveTokenIsTrustedAndUseIsRecorded() {
        IssuedDevice issued = service.trust(sara, null, null);
        clock.advance(Duration.ofDays(3));

        assertThat(service.isTrusted(issued.token(), sara)).isTrue();
        assertThat(stored.get(TwoFactorTokens.sha256(issued.token())).getLastUsedAt())
                .isEqualTo(START.plus(Duration.ofDays(3)));
    }

    @Test
    void trustDoesNotSlideWhenTheDeviceIsUsed() {
        IssuedDevice issued = service.trust(sara, null, null);
        clock.advance(Duration.ofDays(29));
        assertThat(service.isTrusted(issued.token(), sara)).isTrue();

        clock.advance(Duration.ofDays(1));
        assertThat(service.isTrusted(issued.token(), sara)).isFalse();
    }

    @Test
    void anotherUsersTokenIsNeverTrusted() {
        IssuedDevice issued = service.trust(sara, null, null);

        assertThat(service.isTrusted(issued.token(), omar)).isFalse();
    }

    @Test
    void revokedTokenIsNotTrusted() {
        IssuedDevice issued = service.trust(sara, null, null);
        stored.get(TwoFactorTokens.sha256(issued.token())).setRevokedAt(START);

        assertThat(service.isTrusted(issued.token(), sara)).isFalse();
    }

    @Test
    void missingOrUnknownTokenIsNotTrusted() {
        assertThat(service.isTrusted(null, sara)).isFalse();
        assertThat(service.isTrusted("  ", sara)).isFalse();
        assertThat(service.isTrusted("unknown-token", sara)).isFalse();
        assertThat(service.isTrusted("unknown-token", null)).isFalse();
    }

    @Test
    void revokeAllRevokesEveryDeviceOfTheUser() {
        when(repository.revokeAllOfUser(7L, START)).thenReturn(2);

        assertThat(service.revokeAll(7L)).isEqualTo(2);
        assertThat(service.revokeAll(null)).isZero();
        verify(repository).revokeAllOfUser(7L, START);
    }
}
