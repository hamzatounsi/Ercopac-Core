package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorException.Reason;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorService.IssuedChallenge;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TwoFactorServiceTest {

    private static final String SECRET = "test-two-factor-secret-at-least-32-bytes";
    private static final Instant START = Instant.parse("2026-11-28T10:00:00Z");

    @Mock TwoFactorChallengeRepository repository;

    private MutableClock clock;
    private TwoFactorService service;
    private AppUser user;
    private final Map<String, TwoFactorChallenge> stored = new HashMap<>();

    @BeforeEach
    void setUp() {
        clock = new MutableClock(START);
        service = new TwoFactorService(repository, clock, SECRET,
                Duration.ofMinutes(10), 5, Duration.ofSeconds(60), 5, 5);
        user = new AppUser("Sara Ben Ali", "sara@example.com", "hash", Role.EMPLOYEE);
        ReflectionTestUtils.setField(user, "id", 7L);

        // In-memory stand-in for the table, keyed by challenge hash
        lenient().when(repository.save(any(TwoFactorChallenge.class))).thenAnswer(inv -> {
            TwoFactorChallenge challenge = inv.getArgument(0);
            stored.put(challenge.getChallengeHash(), challenge);
            return challenge;
        });
        lenient().when(repository.findForUpdateByChallengeHash(anyString()))
                .thenAnswer(inv -> Optional.ofNullable(stored.get(inv.<String>getArgument(0))));
    }

    @Test
    void issueStoresOnlyHashesAndReturnsASixDigitCode() {
        IssuedChallenge issued = service.issue(user, "10.0.0.1", "Firefox");

        assertThat(issued.code()).matches("\\d{6}");
        assertThat(issued.challengeId()).hasSizeGreaterThanOrEqualTo(43);
        assertThat(issued.expiresAt()).isEqualTo(START.plus(Duration.ofMinutes(10)));
        assertThat(issued.resendAvailableAt()).isEqualTo(START.plusSeconds(60));

        ArgumentCaptor<TwoFactorChallenge> saved = ArgumentCaptor.forClass(TwoFactorChallenge.class);
        verify(repository).save(saved.capture());
        TwoFactorChallenge challenge = saved.getValue();
        assertThat(challenge.getChallengeHash()).isEqualTo(TwoFactorTokens.sha256(issued.challengeId()));
        assertThat(challenge.getChallengeHash()).doesNotContain(issued.challengeId());
        assertThat(challenge.getCodeHash()).hasSize(64).doesNotContain(issued.code());
        assertThat(challenge.getUser()).isSameAs(user);
        assertThat(challenge.getAttemptCount()).isZero();
        assertThat(challenge.getSendCount()).isEqualTo(1);
        assertThat(challenge.getIpAddress()).isEqualTo("10.0.0.1");
    }

    @Test
    void codeIsNotAPlainHashOfTheDigits() {
        IssuedChallenge issued = service.issue(user, null, null);
        TwoFactorChallenge challenge = stored.values().iterator().next();

        assertThat(challenge.getCodeHash()).isNotEqualTo(TwoFactorTokens.sha256(issued.code()));
    }

    @Test
    void newSignInReplacesThePreviousOpenChallenges() {
        service.issue(user, null, null);

        verify(repository).consumeOpenChallengesOfUser(7L, START);
    }

    @Test
    void issueIsRefusedOnceTheHourlyLimitIsReached() {
        when(repository.countByUser_IdAndCreatedAtAfter(eq(7L), any())).thenReturn(5L);

        assertThatThrownBy(() -> service.issue(user, null, null))
                .isInstanceOfSatisfying(TwoFactorException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(Reason.TOO_MANY_CHALLENGES);
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                });
        verify(repository, never()).save(any());
    }

    @Test
    void correctCodeReturnsTheUserAndConsumesTheChallenge() {
        IssuedChallenge issued = service.issue(user, null, null);

        AppUser verified = service.verify(issued.challengeId(), issued.code());

        assertThat(verified).isSameAs(user);
        assertThat(stored.values().iterator().next().getConsumedAt()).isEqualTo(START);
    }

    @Test
    void codeIssuedBeforeAPasswordChangeIsRefusedAndConsumed() {
        IssuedChallenge issued = service.issue(user, null, null);
        assertThat(stored.values().iterator().next().getAuthVersion()).isZero();
        // The password is reset while the code is pending: the user's generation moves on
        ReflectionTestUtils.setField(user, "authVersion", 1L);

        assertReason(() -> service.verifyChallenge(issued.challengeId(), issued.code()), Reason.INVALID_CHALLENGE);
        assertThat(stored.values().iterator().next().getConsumedAt()).isNotNull();
    }

    @Test
    void verifiedChallengeReportsTheGenerationItWasIssuedFor() {
        ReflectionTestUtils.setField(user, "authVersion", 4L);
        IssuedChallenge issued = service.issue(user, 4L, null, null);

        TwoFactorService.VerifiedChallenge verified = service.verifyChallenge(issued.challengeId(), issued.code());

        assertThat(verified.user()).isSameAs(user);
        assertThat(verified.authVersion()).isEqualTo(4L);
    }

    @Test
    void challengeStoredBeforeTheColumnExistedCountsAsGenerationZero() {
        IssuedChallenge issued = service.issue(user, null, null);
        stored.values().iterator().next().setAuthVersion(null);

        assertThat(service.verifyChallenge(issued.challengeId(), issued.code()).authVersion()).isZero();
    }

    @Test
    void codeIsSingleUse() {
        IssuedChallenge issued = service.issue(user, null, null);
        service.verify(issued.challengeId(), issued.code());

        assertReason(() -> service.verify(issued.challengeId(), issued.code()), Reason.INVALID_CHALLENGE);
    }

    @Test
    void wrongCodeCountsAnAttemptAndReportsWhatIsLeft() {
        IssuedChallenge issued = service.issue(user, null, null);

        assertThatThrownBy(() -> service.verify(issued.challengeId(), otherCode(issued.code())))
                .isInstanceOfSatisfying(TwoFactorException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(Reason.INVALID_CODE);
                    assertThat(e.getAttemptsRemaining()).isEqualTo(4);
                    assertThat(e.getUsername()).isEqualTo("sara@example.com");
                    assertThat(e.isWrongCode()).isTrue();
                });
        assertThat(stored.values().iterator().next().getAttemptCount()).isEqualTo(1);
    }

    @Test
    void malformedCodeCountsAsAWrongCode() {
        IssuedChallenge issued = service.issue(user, null, null);

        assertReason(() -> service.verify(issued.challengeId(), "12ab"), Reason.INVALID_CODE);
        assertThat(stored.values().iterator().next().getAttemptCount()).isEqualTo(1);
    }

    @Test
    void codeIsAcceptedWithSurroundingSpaces() {
        IssuedChallenge issued = service.issue(user, null, null);

        assertThat(service.verify(issued.challengeId(), " " + issued.code() + " ")).isSameAs(user);
    }

    @Test
    void fifthWrongCodeClosesTheChallengeEvenForTheRightCode() {
        IssuedChallenge issued = service.issue(user, null, null);
        String wrong = otherCode(issued.code());

        for (int i = 0; i < 4; i++) {
            assertReason(() -> service.verify(issued.challengeId(), wrong), Reason.INVALID_CODE);
        }
        assertThatThrownBy(() -> service.verify(issued.challengeId(), wrong))
                .isInstanceOfSatisfying(TwoFactorException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(Reason.TOO_MANY_ATTEMPTS);
                    assertThat(e.getAttemptsRemaining()).isZero();
                    assertThat(e.isWrongCode()).isTrue();
                });

        assertReason(() -> service.verify(issued.challengeId(), issued.code()), Reason.INVALID_CHALLENGE);
    }

    @Test
    void expiredCodeIsRefused() {
        IssuedChallenge issued = service.issue(user, null, null);
        clock.advance(Duration.ofMinutes(10));

        assertThatThrownBy(() -> service.verify(issued.challengeId(), issued.code()))
                .isInstanceOfSatisfying(TwoFactorException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(Reason.CHALLENGE_EXPIRED);
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.GONE);
                    assertThat(e.isWrongCode()).isFalse();
                });
    }

    @Test
    void unknownOrMissingChallengeIsRefused() {
        assertReason(() -> service.verify("not-a-real-challenge", "123456"), Reason.INVALID_CHALLENGE);
        assertReason(() -> service.verify(null, "123456"), Reason.INVALID_CHALLENGE);
        assertReason(() -> service.resend(" "), Reason.INVALID_CHALLENGE);
    }

    @Test
    void resendWithinTheCooldownIsRefusedWithTheWaitTime() {
        IssuedChallenge issued = service.issue(user, null, null);
        clock.advance(Duration.ofSeconds(20));

        assertThatThrownBy(() -> service.resend(issued.challengeId()))
                .isInstanceOfSatisfying(TwoFactorException.class, e -> {
                    assertThat(e.getReason()).isEqualTo(Reason.RESEND_TOO_SOON);
                    assertThat(e.getRetryAfterSeconds()).isEqualTo(40L);
                });
    }

    @Test
    void resendReplacesTheCodeAndRestartsTheExpiryButNotTheAttempts() {
        IssuedChallenge issued = service.issue(user, null, null);
        String wrong = otherCode(issued.code());
        assertReason(() -> service.verify(issued.challengeId(), wrong), Reason.INVALID_CODE);
        clock.advance(Duration.ofSeconds(60));

        IssuedChallenge resent = service.resend(issued.challengeId());

        TwoFactorChallenge challenge = stored.values().iterator().next();
        assertThat(resent.challengeId()).isEqualTo(issued.challengeId());
        assertThat(resent.expiresAt()).isEqualTo(START.plusSeconds(60).plus(Duration.ofMinutes(10)));
        assertThat(challenge.getSendCount()).isEqualTo(2);
        assertThat(challenge.getAttemptCount()).isEqualTo(1);

        if (!resent.code().equals(issued.code())) {
            assertReason(() -> service.verify(issued.challengeId(), issued.code()), Reason.INVALID_CODE);
        }
        assertThat(service.verify(issued.challengeId(), resent.code())).isSameAs(user);
    }

    @Test
    void resendIsLimitedPerChallenge() {
        IssuedChallenge issued = service.issue(user, null, null);
        for (int i = 0; i < 4; i++) {
            clock.advance(Duration.ofSeconds(60));
            service.resend(issued.challengeId());
        }
        clock.advance(Duration.ofSeconds(60));

        assertReason(() -> service.resend(issued.challengeId()), Reason.TOO_MANY_RESENDS);
    }

    @Test
    void resendIsRefusedForAClosedChallenge() {
        IssuedChallenge issued = service.issue(user, null, null);
        service.verify(issued.challengeId(), issued.code());
        clock.advance(Duration.ofSeconds(60));

        assertReason(() -> service.resend(issued.challengeId()), Reason.INVALID_CHALLENGE);
    }

    @Test
    void secretShorterThan32BytesIsRejected() {
        assertThatThrownBy(() -> new TwoFactorService(repository, clock, "short",
                Duration.ofMinutes(10), 5, Duration.ofSeconds(60), 5, 5))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void devProfileFallsBackToTheJwtSecretWhenNoTwoFactorSecretIsSet() {
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        TwoFactorService fromSpring = new TwoFactorService(repository, dev, "", SECRET, 10, 5, 60, 5, 5);

        IssuedChallenge issued = fromSpring.issue(user, null, null);
        assertThat(fromSpring.verify(issued.challengeId(), issued.code())).isSameAs(user);
    }

    @Test
    void outsideTheDevProfileAMissingTwoFactorSecretStopsStartup() {
        MockEnvironment staging = new MockEnvironment();
        staging.setActiveProfiles("staging");

        assertThatThrownBy(() -> new TwoFactorService(repository, staging, "", SECRET, 10, 5, 60, 5, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TWO_FACTOR_SECRET");
        assertThatThrownBy(() -> new TwoFactorService(repository, new MockEnvironment(), null, SECRET, 10, 5, 60, 5, 5))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void outsideTheDevProfileAShortTwoFactorSecretStopsStartup() {
        assertThatThrownBy(() -> new TwoFactorService(repository, new MockEnvironment(), "too-short", SECRET, 10, 5, 60, 5, 5))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    @Test
    void anExplicitTwoFactorSecretIsUsedInEveryProfile() {
        TwoFactorService fromSpring = new TwoFactorService(repository, new MockEnvironment(), SECRET, "ignored", 10, 5, 60, 5, 5);

        IssuedChallenge issued = fromSpring.issue(user, null, null);
        assertThat(fromSpring.verify(issued.challengeId(), issued.code())).isSameAs(user);
    }

    private static String otherCode(String code) {
        return code.equals("000000") ? "000001" : "000000";
    }

    private static void assertReason(Runnable call, Reason reason) {
        assertThatThrownBy(call::run)
                .isInstanceOfSatisfying(TwoFactorException.class, e -> assertThat(e.getReason()).isEqualTo(reason));
    }
}
