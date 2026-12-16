package com.ercopac.ercopac_tracker.auth.passwordreset;

import com.ercopac.ercopac_tracker.auth.AuthDtos.ResetPasswordRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.ForgotPasswordRequest;
import com.ercopac.ercopac_tracker.auth.AccountCredentialService;
import com.ercopac.ercopac_tracker.auth.AccountCredentialService.UserSessionsRevokedEvent;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorChallengeRepository;
import org.springframework.context.ApplicationEventPublisher;
import com.ercopac.ercopac_tracker.notifications.service.NotificationService;
import com.ercopac.ercopac_tracker.notifications.service.ProjectumMailService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class PasswordResetServiceTest {

    @Mock PasswordResetRequestRepository repository;
    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock PasswordEncoder passwordEncoder;
    @Mock ProjectumMailService mailService;
    @Mock TrustedDeviceService trustedDeviceService;
    @Mock TwoFactorChallengeRepository challengeRepository;
    @Mock ApplicationEventPublisher events;

    private PasswordResetService service;
    private AppUser user;
    private PasswordResetRequest resetRequest;

    @BeforeEach
    void setUp() {
        service = serviceWith(passwordEncoder);
        user = new AppUser("Sara Ben Ali", "sara@example.com", "old-hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(user, "id", 7L);

        resetRequest = new PasswordResetRequest();
        resetRequest.setUser(user);
        resetRequest.setStatus(PasswordResetStatus.APPROVED);
        resetRequest.setToken("reset-token");
        resetRequest.setTokenExpiresAt(LocalDateTime.now().plusMinutes(30));
        lenient().when(repository.findWithLockByToken("reset-token")).thenReturn(Optional.of(resetRequest));
    }

    @Test
    void resettingThePasswordRevokesEveryTrustedDevice() {
        when(passwordEncoder.encode("NewPassword123")).thenReturn("new-hash");

        service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123"));

        assertThat(user.getPasswordHash()).isEqualTo("new-hash");
        assertThat(resetRequest.getStatus()).isEqualTo(PasswordResetStatus.USED);
        assertThat(resetRequest.getToken()).isNull();
        verify(trustedDeviceService).revokeAll(7L);
    }

    @Test
    void usedTokenCannotResetThePasswordAgain() {
        when(passwordEncoder.encode("NewPassword123")).thenReturn("new-hash");
        service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123"));
        assertThatThrownBy(() -> service.resetPassword(new ResetPasswordRequest("reset-token", "AnotherPassword123")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verify(passwordEncoder, never()).encode("AnotherPassword123");
    }

    @Test
    void expiredTokenDoesNotChangeThePasswordOrTrust() {
        resetRequest.setTokenExpiresAt(LocalDateTime.now().minusSeconds(1));
        assertThatThrownBy(() -> service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        assertThat(user.getPasswordHash()).isEqualTo("old-hash");
        verify(passwordEncoder, never()).encode(any());
        verify(trustedDeviceService, never()).revokeAll(any());
    }

    @Test
    void resetUsesLoginCompatibleBcryptWithoutChangingPasswordWhitespace() {
        PasswordResetService bcryptService = serviceWith(new BCryptPasswordEncoder());

        bcryptService.resetPassword(new ResetPasswordRequest("reset-token", " New password 123 "));

        assertThat(new BCryptPasswordEncoder().matches(" New password 123 ", user.getPasswordHash())).isTrue();
        assertThat(new BCryptPasswordEncoder().matches("New password 123", user.getPasswordHash())).isFalse();
        verify(userRepository).save(user);
    }

    @Test
    void resetRequestMatchesLoginEmailCaseInsensitively() {
        service.requestReset(new ForgotPasswordRequest(" SARA@EXAMPLE.COM "));
        verify(userRepository).findByEmailIgnoreCase("SARA@EXAMPLE.COM");
    }

    @Test
    void aRefusedResetKeepsTheTrustedDevices() {
        assertThatThrownBy(() -> service.resetPassword(new ResetPasswordRequest("reset-token", "short")))
                .isInstanceOf(IllegalArgumentException.class);

        verify(trustedDeviceService, never()).revokeAll(any());
        verify(userRepository, never()).incrementAuthVersion(any());
        assertThat(user.getPasswordHash()).isEqualTo("old-hash");
    }

    @Test
    void resettingThePasswordEndsEverySessionOfOnlyThatUser() {
        when(passwordEncoder.encode("NewPassword123")).thenReturn("new-hash");

        service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123"));

        // Issued JWTs (auth_version), open e-mail codes, trusted browsers and other reset links
        verify(userRepository).incrementAuthVersion(7L);
        verify(userRepository, never()).incrementAuthVersion(org.mockito.ArgumentMatchers.longThat(id -> id != 7L));
        verify(challengeRepository).consumeOpenChallengesOfUser(eq(7L), any());
        verify(repository).expireOpenRequestsOfUser(eq(7L), eq(PasswordResetStatus.EXPIRED),
                eq(java.util.List.of(PasswordResetStatus.PENDING, PasswordResetStatus.APPROVED)));
        verify(events).publishEvent(new UserSessionsRevokedEvent(7L));
    }

    @Test
    void theUsedRequestIsMarkedUsedBeforeOtherRequestsAreExpired() {
        when(passwordEncoder.encode("NewPassword123")).thenReturn("new-hash");
        org.mockito.InOrder order = inOrder(repository);

        service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123"));

        // The bulk expiry flushes first, so the request already saved as USED is not touched
        order.verify(repository).save(resetRequest);
        order.verify(repository).expireOpenRequestsOfUser(eq(7L), any(), any());
        assertThat(resetRequest.getStatus()).isEqualTo(PasswordResetStatus.USED);
    }

    @Test
    void unknownResetTokenIsRejected() {
        when(repository.findWithLockByToken("unknown")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetPassword(new ResetPasswordRequest("unknown", "NewPassword123")))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
        verify(userRepository, never()).incrementAuthVersion(any());
    }

    private PasswordResetService serviceWith(PasswordEncoder encoder) {
        AccountCredentialService credentials = new AccountCredentialService(userRepository, encoder,
                trustedDeviceService, challengeRepository, repository, events);
        return new PasswordResetService(repository, userRepository, notificationService,
                mailService, "http://localhost:4200", credentials);
    }
}
