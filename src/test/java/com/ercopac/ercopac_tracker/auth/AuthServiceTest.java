package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorChallengeResponse;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorResendRequest;
import com.ercopac.ercopac_tracker.auth.AuthDtos.TwoFactorVerifyRequest;
import com.ercopac.ercopac_tracker.auth.AuthService.LoginResult;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequestRepository;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetStatus;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService.IssuedDevice;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException.Reason;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorService;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorService.IssuedChallenge;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    private static final LoginClient CLIENT = new LoginClient("10.0.0.1", "Firefox");

    @Mock AuthenticationManager authManager;
    @Mock JwtService jwtService;
    @Mock UserRepository userRepository;
    @Mock PasswordResetRequestRepository passwordResetRequestRepository;
    @Mock LoginAttemptService loginAttemptService;
    @Mock TwoFactorService twoFactorService;
    @Mock TrustedDeviceService trustedDeviceService;
    @Mock TwoFactorCodeSender codeSender;

    private AuthService service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        service = new AuthService(authManager, jwtService, userRepository, passwordResetRequestRepository,
                loginAttemptService, twoFactorService, trustedDeviceService, codeSender);

        Organisation organisation = new Organisation();
        organisation.setId(10L);
        organisation.setName("Tenant");
        organisation.setCode("TENANT");
        organisation.setMaxFailedLogins(3);
        user = new AppUser("Sara Ben Ali", "sara@example.com", "hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(user, "id", 7L);
        user.setOrganisation(organisation);

        lenient().when(userRepository.findByEmailIgnoreCase("sara@example.com")).thenReturn(Optional.of(user));
        lenient().when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        lenient().when(jwtService.generateToken(anyLong(), anyString(), anyString(), anyCollection(),
                any(), any(), anyString(), anyLong())).thenReturn("jwt");
    }

    @Test
    void trustedBrowserGetsTheJwtWithoutACode() {
        when(trustedDeviceService.isTrusted("device-token", user)).thenReturn(true);

        LoginResult result = service.login(new LoginRequest("sara@example.com", "pw"), CLIENT, "device-token");

        assertThat(result.response().token()).isEqualTo("jwt");
        assertThat(result.response().twoFactorRequired()).isFalse();
        assertThat(result.trustedDevice()).isNull();
        verify(twoFactorService, never()).issue(any(), any(), any());
        verify(codeSender, never()).sendCode(any(), any(), any(), any(), any());
        verify(loginAttemptService).recordSuccess("sara@example.com", "10.0.0.1");
    }

    @Test
    void untrustedBrowserGetsAChallengeAndTheCodeIsSentButNoJwt() {
        when(twoFactorService.issue(user, "10.0.0.1", "Firefox")).thenReturn(challenge("123456"));

        LoginResult result = service.login(new LoginRequest("sara@example.com", "pw"), CLIENT, null);

        LoginResponse response = result.response();
        assertThat(response.token()).isNull();
        assertThat(response.twoFactorRequired()).isTrue();
        assertThat(response.challengeId()).isEqualTo("challenge-id");
        assertThat(response.maskedEmail()).isEqualTo("s***@example.com");
        assertThat(response.codeExpiresInSeconds()).isBetween(590L, 600L);
        assertThat(response.resendAvailableInSeconds()).isBetween(50L, 60L);
        assertThat(response.roles()).isEmpty();
        assertThat(response.organisationId()).isNull();
        verify(codeSender).sendCode(eq(user), eq("123456"), any(Duration.class), eq("10.0.0.1"), eq("Firefox"));
        verify(jwtService, never()).generateToken(anyLong(), anyString(), anyString(), anyCollection(),
                any(), any(), anyString(), anyLong());
        // The password alone is not a successful sign-in
        verify(loginAttemptService, never()).recordSuccess(any(), any());
    }

    @Test
    void wrongPasswordCountsAFailureAndSendsNoCode() {
        when(authManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> service.login(new LoginRequest("sara@example.com", "wrong"), CLIENT, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
        verify(loginAttemptService).recordFailure("sara@example.com", "10.0.0.1", 3);
        verify(twoFactorService, never()).issue(any(), any(), any());
    }

    @Test
    void pendingPasswordResetStillAnswersBeforeTheCodeStep() {
        when(passwordResetRequestRepository.existsByUser_IdAndStatus(7L, PasswordResetStatus.PENDING)).thenReturn(true);

        LoginResult result = service.login(new LoginRequest("sara@example.com", "pw"), CLIENT, null);

        assertThat(result.response().passwordResetRequired()).isTrue();
        assertThat(result.response().resetStatus()).isEqualTo("PENDING");
        assertThat(result.response().token()).isNull();
        verify(twoFactorService, never()).issue(any(), any(), any());
    }

    @Test
    void inactiveAccountIsRefusedBeforeAnyCodeIsSent() {
        user.setActive(false);

        assertThatThrownBy(() -> service.login(new LoginRequest("sara@example.com", "pw"), CLIENT, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(codeSender, never()).sendCode(any(), any(), any(), any(), any());
    }

    @Test
    void codeThatCannotBeSentGivesServiceUnavailable() {
        when(twoFactorService.issue(user, "10.0.0.1", "Firefox")).thenReturn(challenge("123456"));
        doThrow(new IllegalStateException("smtp down")).when(codeSender)
                .sendCode(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> service.login(new LoginRequest("sara@example.com", "pw"), CLIENT, null))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void correctCodeIssuesTheJwtTrustsTheBrowserAndClearsFailures() {
        IssuedDevice device = new IssuedDevice("device-token", Instant.now().plus(Duration.ofDays(30)), Duration.ofDays(30));
        when(twoFactorService.verify("challenge-id", "123456")).thenReturn(user);
        when(trustedDeviceService.trust(user, "10.0.0.1", "Firefox")).thenReturn(device);

        LoginResult result = service.verifyTwoFactor(new TwoFactorVerifyRequest("challenge-id", "123456"), CLIENT);

        assertThat(result.response().token()).isEqualTo("jwt");
        assertThat(result.response().roles()).containsExactly("EMPLOYEE");
        assertThat(result.response().organisationId()).isEqualTo(10L);
        assertThat(result.trustedDevice()).isSameAs(device);
        verify(loginAttemptService).assertNotLocked("sara@example.com");
        verify(loginAttemptService).recordSuccess("sara@example.com", "10.0.0.1");
    }

    @Test
    void wrongCodeCountsAsAFailedLogin() {
        when(twoFactorService.verify("challenge-id", "000000"))
                .thenThrow(new TwoFactorException(Reason.INVALID_CODE, "sara@example.com", 4, null));

        assertThatThrownBy(() -> service.verifyTwoFactor(new TwoFactorVerifyRequest("challenge-id", "000000"), CLIENT))
                .isInstanceOf(TwoFactorException.class);
        verify(loginAttemptService).recordFailure("sara@example.com", "10.0.0.1", 3);
        verify(trustedDeviceService, never()).trust(any(), any(), any());
        verify(loginAttemptService, never()).recordSuccess(any(), any());
    }

    @Test
    void expiredChallengeIsNotCountedAsAFailedLogin() {
        when(twoFactorService.verify("challenge-id", "123456"))
                .thenThrow(new TwoFactorException(Reason.CHALLENGE_EXPIRED, "sara@example.com", null, null));

        assertThatThrownBy(() -> service.verifyTwoFactor(new TwoFactorVerifyRequest("challenge-id", "123456"), CLIENT))
                .isInstanceOf(TwoFactorException.class);
        verify(loginAttemptService, never()).recordFailure(any(), any(), anyInt());
    }

    @Test
    void accountDeactivatedWhileTheCodeWasPendingIsRefused() {
        when(twoFactorService.verify("challenge-id", "123456")).thenReturn(user);
        user.setActive(false);

        assertThatThrownBy(() -> service.verifyTwoFactor(new TwoFactorVerifyRequest("challenge-id", "123456"), CLIENT))
                .isInstanceOfSatisfying(ResponseStatusException.class,
                        e -> assertThat(e.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(trustedDeviceService, never()).trust(any(), any(), any());
    }

    @Test
    void resendSendsTheNewCode() {
        when(twoFactorService.resend("challenge-id")).thenReturn(challenge("654321"));

        TwoFactorChallengeResponse response = service.resendTwoFactorCode(new TwoFactorResendRequest("challenge-id"), CLIENT);

        assertThat(response.maskedEmail()).isEqualTo("s***@example.com");
        assertThat(response.resendAvailableInSeconds()).isBetween(50L, 60L);
        verify(codeSender).sendCode(eq(user), eq("654321"), any(Duration.class), eq("10.0.0.1"), eq("Firefox"));
    }

    @Test
    void emailIsMasked() {
        assertThat(AuthService.maskEmail("sara@example.com")).isEqualTo("s***@example.com");
        assertThat(AuthService.maskEmail("a@b.io")).isEqualTo("a***@b.io");
        assertThat(AuthService.maskEmail("not-an-email")).isEqualTo("***");
    }

    private IssuedChallenge challenge(String code) {
        Instant now = Instant.now();
        return new IssuedChallenge("challenge-id", code, user, now.plus(Duration.ofMinutes(10)), now.plusSeconds(60));
    }
}
