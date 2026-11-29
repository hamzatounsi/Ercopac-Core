package com.ercopac.ercopac_tracker.auth.passwordreset;

import com.ercopac.ercopac_tracker.auth.AuthDtos.ResetPasswordRequest;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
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

    private PasswordResetService service;
    private AppUser user;
    private PasswordResetRequest resetRequest;

    @BeforeEach
    void setUp() {
        service = new PasswordResetService(repository, userRepository, notificationService, passwordEncoder,
                mailService, "http://localhost:4200", trustedDeviceService);
        user = new AppUser("Sara Ben Ali", "sara@example.com", "old-hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(user, "id", 7L);

        resetRequest = new PasswordResetRequest();
        resetRequest.setUser(user);
        resetRequest.setStatus(PasswordResetStatus.APPROVED);
        resetRequest.setToken("reset-token");
        resetRequest.setTokenExpiresAt(LocalDateTime.now().plusMinutes(30));
        when(repository.findByToken("reset-token")).thenReturn(Optional.of(resetRequest));
    }

    @Test
    void resettingThePasswordRevokesEveryTrustedDevice() {
        when(passwordEncoder.encode("NewPassword123")).thenReturn("new-hash");

        service.resetPassword(new ResetPasswordRequest("reset-token", "NewPassword123"));

        assertThat(user.getPasswordHash()).isEqualTo("new-hash");
        assertThat(resetRequest.getStatus()).isEqualTo(PasswordResetStatus.USED);
        verify(trustedDeviceService).revokeAll(7L);
    }

    @Test
    void aRefusedResetKeepsTheTrustedDevices() {
        assertThatThrownBy(() -> service.resetPassword(new ResetPasswordRequest("reset-token", "short")))
                .isInstanceOf(IllegalArgumentException.class);

        verify(trustedDeviceService, never()).revokeAll(any());
        assertThat(user.getPasswordHash()).isEqualTo("old-hash");
    }
}
