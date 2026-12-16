package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequest;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequestRepository;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetService;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetStatus;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verify;

/**
 * Real backend integration test (isolated in-memory H2 database, no e-mail): a password reset ends
 * every session of the user, and only that user, across HTTP and the ticket WebSocket.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:session_revocation;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE;LOCK_TIMEOUT=10000",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.seed.enabled=false",
        "app.bootstrap-owner.enabled=false",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes",
        "app.frontend-base-url=http://localhost:4200"
})
class PasswordResetSessionRevocationIntegrationTest {

    private static final String OLD_PASSWORD = "Old password 123";
    private static final String NEW_PASSWORD = " New password 456 ";
    private static final String PROTECTED = "/api/users/me/preferences";

    @Autowired TestRestTemplate restTemplate;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired PasswordResetRequestRepository resetRequests;
    @Autowired PasswordResetService passwordResetService;
    @Autowired AccountCredentialService credentials;
    @Autowired JwtService jwtService;
    @Autowired PlatformTransactionManager transactionManager;
    @LocalServerPort int port;

    // Captures the e-mail code instead of sending it
    @MockitoBean TwoFactorCodeSender codeSender;

    private Organisation organisation;
    private AppUser sara;
    private AppUser other;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        organisation = new Organisation();
        organisation.setName("Revocation Org " + suffix);
        organisation.setCode("REV" + suffix);
        organisation = organisations.save(organisation);

        sara = saveUser("sara" + suffix + "@revocation.test", Role.H24_LEAD, organisation);
        other = saveUser("other" + suffix + "@revocation.test", Role.H24_LEAD, organisation);
    }

    @Test
    void passwordResetRevokesEveryEarlierSessionOfThatUserOnly() {
        // Two browsers signed in before the reset: one through the e-mail code, one as a trusted browser
        LoginResponse challenge = login(sara.getEmail(), OLD_PASSWORD, null).getBody();
        ResponseEntity<LoginResponse> firstBrowser = verifyCode(challenge.challengeId(), lastCode(sara));
        String firstJwt = firstBrowser.getBody().token();
        String deviceCookie = cookie(firstBrowser);
        LoginResponse trusted = login(sara.getEmail(), OLD_PASSWORD, deviceCookie).getBody();
        assertThat(trusted.twoFactorRequired()).isFalse();
        String secondJwt = trusted.token();
        assertThat(jwtService.extractAuthVersion(secondJwt)).isZero();

        // A third browser is waiting for its e-mail code when the reset happens
        LoginResponse pending = login(sara.getEmail(), OLD_PASSWORD, null).getBody();
        String pendingCode = lastCode(sara);

        String otherJwt = signIn(other, OLD_PASSWORD);
        // A token issued before the authVersion claim existed (rollout compatibility)
        String legacyJwt = legacyToken(sara);

        assertThat(get(firstJwt)).isEqualTo(HttpStatus.OK);
        assertThat(get(secondJwt)).isEqualTo(HttpStatus.OK);
        assertThat(get(legacyJwt)).isEqualTo(HttpStatus.OK);

        String resetToken = approvedResetRequest(sara, LocalDateTime.now().plusMinutes(30));
        PasswordResetRequest olderLink = approvedResetEntity(sara, LocalDateTime.now().plusMinutes(30));
        assertThat(reset(resetToken, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Every earlier token of the user stops working; another user's session is untouched
        assertThat(get(firstJwt)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(secondJwt)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(legacyJwt)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(otherJwt)).isEqualTo(HttpStatus.OK);
        assertThat(users.findAuthVersionById(other.getId())).contains(0L);

        // The pending e-mail code can no longer finish a sign-in
        ResponseEntity<Map> pendingVerify = restTemplate.postForEntity("/api/auth/2fa/verify",
                Map.of("challengeId", pending.challengeId(), "code", pendingCode), Map.class);
        assertThat(pendingVerify.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(pendingVerify.getBody()).containsEntry("code", "TWO_FACTOR_INVALID_CHALLENGE");

        // The reset token is single use, and the other outstanding link was expired with it
        assertThat(reset(resetToken, "Another password 789").getStatusCode().is4xxClientError()).isTrue();
        assertThat(resetRequests.findById(olderLink.getId()).orElseThrow().getStatus()).isEqualTo(PasswordResetStatus.EXPIRED);
        assertThat(reset(olderLink.getToken(), "Another password 789").getStatusCode().is4xxClientError()).isTrue();

        // Old password refused; the new one works at once, still through the e-mail code
        assertThat(login(sara.getEmail(), OLD_PASSWORD, deviceCookie).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        LoginResponse afterReset = login(sara.getEmail(), NEW_PASSWORD, deviceCookie).getBody();
        assertThat(afterReset.token()).isNull();
        assertThat(afterReset.twoFactorRequired()).isTrue();
        String newJwt = verifyCode(afterReset.challengeId(), lastCode(sara)).getBody().token();
        assertThat(jwtService.extractAuthVersion(newJwt)).isEqualTo(1L);
        assertThat(get(newJwt)).isEqualTo(HttpStatus.OK);

        // The password was stored exactly as typed (no trimming)
        AppUser reloaded = users.findById(sara.getId()).orElseThrow();
        assertThat(passwordEncoder.matches(NEW_PASSWORD, reloaded.getPasswordHash())).isTrue();
        assertThat(passwordEncoder.matches(NEW_PASSWORD.trim(), reloaded.getPasswordHash())).isFalse();
    }

    @Test
    void userSpecificAndAuthenticationAnswersAreNeverStoredByCaches() {
        String jwt = signIn(sara, OLD_PASSWORD);
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        ResponseEntity<String> api = restTemplate.exchange(PROTECTED, HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(api.getHeaders().getCacheControl()).contains("no-store");

        ResponseEntity<LoginResponse> login = login(sara.getEmail(), OLD_PASSWORD, null);
        assertThat(login.getHeaders().getCacheControl()).contains("no-store");
        assertThat(reset("unknown-token", NEW_PASSWORD).getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void expiredResetTokenChangesNothing() {
        String jwt = signIn(sara, OLD_PASSWORD);
        String expired = approvedResetRequest(sara, LocalDateTime.now().minusMinutes(1));

        assertThat(reset(expired, NEW_PASSWORD).getStatusCode().is4xxClientError()).isTrue();

        assertThat(get(jwt)).isEqualTo(HttpStatus.OK);
        assertThat(login(sara.getEmail(), OLD_PASSWORD, null).getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(users.findAuthVersionById(sara.getId())).contains(0L);
    }

    @Test
    void anotherOrganisationsAdminCannotApproveTheResetRequest() {
        Organisation otherOrg = new Organisation();
        otherOrg.setName("Other tenant " + System.nanoTime());
        otherOrg.setCode("OTH" + System.nanoTime());
        otherOrg = organisations.save(otherOrg);
        AppUser foreignAdmin = saveUser("admin" + System.nanoTime() + "@other.test", Role.ORG_ADMIN, otherOrg);

        PasswordResetRequest request = new PasswordResetRequest();
        request.setUser(sara);
        request.setOrganisationId(organisation.getId());
        request.setStatus(PasswordResetStatus.PENDING);
        request.setRequestedAt(LocalDateTime.now());
        PasswordResetRequest saved = resetRequests.save(request);

        assertThatThrownBy(() -> passwordResetService.approve(saved.getId(), foreignAdmin.getId()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(resetRequests.findById(saved.getId()).orElseThrow().getStatus()).isEqualTo(PasswordResetStatus.PENDING);
    }

    @Test
    void revokedTokenLosesItsTicketWebSocketAndCannotOpenANewOne() throws Exception {
        String jwt = signIn(sara, OLD_PASSWORD);
        CompletableFuture<CloseStatus> closed = new CompletableFuture<>();
        WebSocketSession socket = new StandardWebSocketClient().execute(new TextWebSocketHandler() {
            @Override
            public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
                closed.complete(status);
            }
        }, "ws://localhost:" + port + "/ws/tickets?token=" + jwt).get(10, TimeUnit.SECONDS);
        assertThat(socket.isOpen()).isTrue();

        String resetToken = approvedResetRequest(sara, LocalDateTime.now().plusMinutes(30));
        assertThat(reset(resetToken, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);

        // Closed by the server right after the reset commits
        assertThat(closed.get(10, TimeUnit.SECONDS).getCode()).isEqualTo(4401);

        // The same token can no longer open the channel
        assertThatThrownBy(() -> new StandardWebSocketClient().execute(new TextWebSocketHandler(),
                "ws://localhost:" + port + "/ws/tickets?token=" + jwt).get(10, TimeUnit.SECONDS))
                .isInstanceOf(ExecutionException.class);
    }

    @Test
    void concurrentRevocationsAreNeverLost() throws Exception {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        CountDownLatch firstHoldsTheRow = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> first = pool.submit(() -> tx.executeWithoutResult(status -> {
                credentials.revokeAllSessions(sara.getId());
                firstHoldsTheRow.countDown();
                await(release);
            }));
            assertThat(firstHoldsTheRow.await(10, TimeUnit.SECONDS)).isTrue();
            // Blocks on the row lock until the first transaction commits, then increments again
            Future<?> second = pool.submit(() -> tx.executeWithoutResult(status ->
                    credentials.revokeAllSessions(sara.getId())));
            Thread.sleep(200);
            release.countDown();
            first.get(15, TimeUnit.SECONDS);
            second.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(users.findAuthVersionById(sara.getId())).contains(2L);
        assertThat(users.findAuthVersionById(other.getId())).contains(0L);
    }

    @Test
    void tokenIssuedForAnEarlierGenerationIsRefusedEvenIfIssuedAfterTheChange() {
        // Models a login whose password check happened before a concurrent reset committed:
        // AuthService issues the token with the generation it checked, which is then stale.
        String staleJwt = jwtService.generateToken(sara.getId(), sara.getEmail(), sara.getFullName(),
                List.of("H24_LEAD"), organisation.getId(), organisation.getName(), "INTERNAL", 0L, 3_600_000L);
        new TransactionTemplate(transactionManager).executeWithoutResult(status ->
                credentials.changePassword(users.findById(sara.getId()).orElseThrow(), NEW_PASSWORD));

        assertThat(get(staleJwt)).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---------- helpers ----------

    private AppUser saveUser(String email, Role role, Organisation organisation) {
        AppUser user = new AppUser("User " + email, email, passwordEncoder.encode(OLD_PASSWORD), role);
        user.setOrganisation(organisation);
        return users.save(user);
    }

    private String signIn(AppUser user, String password) {
        LoginResponse challenge = login(user.getEmail(), password, null).getBody();
        return verifyCode(challenge.challengeId(), lastCode(user)).getBody().token();
    }

    private String legacyToken(AppUser user) {
        return jwtService.generateToken(user.getId(), user.getEmail(), user.getFullName(), List.of("H24_LEAD"),
                organisation.getId(), organisation.getName(), "INTERNAL", 3_600_000L);
    }

    private ResponseEntity<LoginResponse> login(String email, String password, String deviceCookie) {
        HttpHeaders headers = new HttpHeaders();
        if (deviceCookie != null) {
            headers.put(HttpHeaders.COOKIE, List.of(deviceCookie));
        }
        clearInvocations(codeSender);
        return restTemplate.exchange("/api/auth/login", HttpMethod.POST,
                new HttpEntity<>(Map.of("username", email, "password", password), headers), LoginResponse.class);
    }

    private ResponseEntity<LoginResponse> verifyCode(String challengeId, String code) {
        ResponseEntity<LoginResponse> response = restTemplate.postForEntity("/api/auth/2fa/verify",
                Map.of("challengeId", challengeId, "code", code), LoginResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response;
    }

    private String lastCode(AppUser user) {
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(codeSender, atLeastOnce()).sendCode(
                org.mockito.ArgumentMatchers.argThat(u -> u != null && u.getId().equals(user.getId())),
                code.capture(), any(), any(), any());
        return code.getValue();
    }

    private static String cookie(ResponseEntity<?> response) {
        String setCookie = response.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
        return setCookie.substring(0, setCookie.indexOf(';'));
    }

    private HttpStatus get(String jwt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        return HttpStatus.valueOf(restTemplate.exchange(PROTECTED, HttpMethod.GET, new HttpEntity<>(headers), String.class)
                .getStatusCode().value());
    }

    private ResponseEntity<Map> reset(String token, String password) {
        return restTemplate.postForEntity("/api/auth/password-reset/reset",
                Map.of("token", token, "newPassword", password), Map.class);
    }

    private String approvedResetRequest(AppUser user, LocalDateTime expiresAt) {
        return approvedResetEntity(user, expiresAt).getToken();
    }

    private PasswordResetRequest approvedResetEntity(AppUser user, LocalDateTime expiresAt) {
        PasswordResetRequest request = new PasswordResetRequest();
        request.setUser(user);
        request.setOrganisationId(organisation.getId());
        request.setStatus(PasswordResetStatus.APPROVED);
        request.setRequestedAt(LocalDateTime.now().minusMinutes(5));
        request.setApprovedAt(LocalDateTime.now().minusMinutes(1));
        request.setToken("reset-" + System.nanoTime());
        request.setTokenExpiresAt(expiresAt);
        return resetRequests.save(request);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
