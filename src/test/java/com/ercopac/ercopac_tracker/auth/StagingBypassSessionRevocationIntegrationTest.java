package com.ercopac.ercopac_tracker.auth;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequest;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetRequestRepository;
import com.ercopac.ercopac_tracker.auth.passwordreset.PasswordResetStatus;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Real backend on the staging profile with the staging e-mail code bypass switched on (isolated H2,
 * no e-mail). Tokens it issues carry the session generation and die on a password reset. Also runs
 * with AUTH_JWT_ACCEPT_LEGACY_TOKENS=false, the setting used once the legacy grace period is over.
 */
@ActiveProfiles("staging")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "PROJECTUM_DEPLOYMENT_ENV=staging",
        "PROJECTUM_SKIP_EMAIL_2FA=true",
        "AUTH_JWT_ACCEPT_LEGACY_TOKENS=false",
        "FRONTEND_BASE_URL=http://localhost:4200",
        "logging.file.name=",
        "ticketing.storage.path=target/test-uploads/tickets",
        "crm.storage.path=target/test-uploads/crm",
        "spring.datasource.url=jdbc:h2:mem:staging_bypass;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class StagingBypassSessionRevocationIntegrationTest {

    private static final String OLD_PASSWORD = "Old password 123";
    private static final String NEW_PASSWORD = "New password 456";
    private static final String PROTECTED = "/api/users/me/preferences";

    @Autowired TestRestTemplate restTemplate;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired PasswordResetRequestRepository resetRequests;
    @Autowired JwtService jwtService;
    @Autowired StagingTwoFactorBypass bypass;

    @MockitoBean TwoFactorCodeSender codeSender;

    @Test
    void bypassedSessionsAreRevokedByAPasswordResetAndLegacyTokensAreRefused() {
        assertThat(bypass.isActive()).isTrue();
        String suffix = Long.toString(System.nanoTime());
        Organisation organisation = new Organisation();
        organisation.setName("Staging Org " + suffix);
        organisation.setCode("STG" + suffix);
        organisation = organisations.save(organisation);
        AppUser tester = saveUser("tester" + suffix + "@staging.test", organisation);
        AppUser other = saveUser("other" + suffix + "@staging.test", organisation);

        // No e-mail code on staging: the password alone yields a generation-0 token
        LoginResponse first = login(tester.getEmail(), OLD_PASSWORD).getBody();
        assertThat(first.twoFactorRequired()).isFalse();
        assertThat(first.token()).isNotBlank();
        assertThat(jwtService.extractAuthVersion(first.token())).isZero();
        String otherToken = login(other.getEmail(), OLD_PASSWORD).getBody().token();
        verify(codeSender, never()).sendCode(any(), any(), any(), any(), any());

        // The bypass does not bypass the password
        assertThat(login(tester.getEmail(), "wrong password").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        // With AUTH_JWT_ACCEPT_LEGACY_TOKENS=false a token without the claim is refused even at generation 0
        String legacy = jwtService.generateToken(tester.getId(), tester.getEmail(), tester.getFullName(),
                List.of("H24_LEAD"), organisation.getId(), organisation.getName(), "INTERNAL", 3_600_000L);
        assertThat(get(legacy)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(first.token())).isEqualTo(HttpStatus.OK);

        String resetToken = "reset-" + suffix;
        PasswordResetRequest request = new PasswordResetRequest();
        request.setUser(tester);
        request.setOrganisationId(organisation.getId());
        request.setStatus(PasswordResetStatus.APPROVED);
        request.setRequestedAt(LocalDateTime.now().minusMinutes(5));
        request.setApprovedAt(LocalDateTime.now().minusMinutes(1));
        request.setToken(resetToken);
        request.setTokenExpiresAt(LocalDateTime.now().plusMinutes(30));
        resetRequests.save(request);
        ResponseEntity<Map> reset = restTemplate.postForEntity("/api/auth/password-reset/reset",
                Map.of("token", resetToken, "newPassword", NEW_PASSWORD), Map.class);
        assertThat(reset.getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(get(first.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(get(otherToken)).isEqualTo(HttpStatus.OK);
        assertThat(login(tester.getEmail(), OLD_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        String renewed = login(tester.getEmail(), NEW_PASSWORD).getBody().token();
        assertThat(jwtService.extractAuthVersion(renewed)).isEqualTo(1L);
        assertThat(get(renewed)).isEqualTo(HttpStatus.OK);
    }

    private AppUser saveUser(String email, Organisation organisation) {
        AppUser user = new AppUser("User " + email, email, passwordEncoder.encode(OLD_PASSWORD), Role.H24_LEAD);
        user.setOrganisation(organisation);
        return users.save(user);
    }

    private ResponseEntity<LoginResponse> login(String email, String password) {
        return restTemplate.postForEntity("/api/auth/login", Map.of("username", email, "password", password),
                LoginResponse.class);
    }

    private HttpStatus get(String jwt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        return HttpStatus.valueOf(restTemplate.exchange(PROTECTED, HttpMethod.GET, new HttpEntity<>(headers), String.class)
                .getStatusCode().value());
    }
}
