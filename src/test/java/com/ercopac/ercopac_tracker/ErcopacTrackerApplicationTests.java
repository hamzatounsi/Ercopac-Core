package com.ercopac.ercopac_tracker;

import com.ercopac.ercopac_tracker.auth.AuthDtos.LoginResponse;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceRepository;
import com.ercopac.ercopac_tracker.auth.twofactor.TrustedDeviceService;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorChallengeRepository;
import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.seed.DefaultPlatformOwnerBootstrap;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ercopac;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.seed.enabled=false",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class ErcopacTrackerApplicationTests {

	private static final String OWNER_EMAIL = "owner@projectum.com";
	private static final String OWNER_PASSWORD = "Projectum123!";

	@Autowired private TestRestTemplate restTemplate;
	@Autowired private UserRepository userRepository;
	@Autowired private PasswordEncoder passwordEncoder;
	@Autowired private DefaultPlatformOwnerBootstrap defaultPlatformOwnerBootstrap;
	@Autowired private JwtService jwtService;
	@Autowired private TrustedDeviceService trustedDeviceService;
	@Autowired private TwoFactorChallengeRepository challengeRepository;
	@Autowired private TrustedDeviceRepository trustedDeviceRepository;

	// Captures the code instead of e-mailing it
	@MockitoBean private TwoFactorCodeSender codeSender;

	@Test
	void contextLoads() {
	}

	@Test
	void defaultPlatformOwnerIsPreservedRecreatedAndCanLogIn() {
		AppUser owner = userRepository.findByEmailIgnoreCase(OWNER_EMAIL).orElseThrow();
		Long originalId = owner.getId();
		String originalPasswordHash = owner.getPasswordHash();
		assertThat(owner.getRoles()).containsExactly(Role.PLATFORM_OWNER);
		assertThat(owner.isActive()).isTrue();
		assertThat(owner.getOrganisation()).isNull();
		assertThat(owner.getDepartment()).isNull();
		assertThat(owner.getResourceType()).isNull();
		assertThat(passwordEncoder.matches(OWNER_PASSWORD, originalPasswordHash)).isTrue();

		defaultPlatformOwnerBootstrap.run();
		AppUser preservedOwner = userRepository.findByEmailIgnoreCase(OWNER_EMAIL).orElseThrow();
		assertThat(preservedOwner.getId()).isEqualTo(originalId);
		assertThat(preservedOwner.getPasswordHash()).isEqualTo(originalPasswordHash);

		// Other tests may have left sign-in rows that reference the owner
		challengeRepository.deleteAll();
		trustedDeviceRepository.deleteAll();
		userRepository.delete(preservedOwner);
		userRepository.flush();
		defaultPlatformOwnerBootstrap.run();
		AppUser recreatedOwner = userRepository.findByEmailIgnoreCase(OWNER_EMAIL).orElseThrow();

		// A new browser gets a code challenge, never a JWT
		LoginResponse challenge = login(null);
		assertThat(challenge.token()).isNull();
		assertThat(challenge.twoFactorRequired()).isTrue();
		assertThat(challenge.challengeId()).isNotBlank();
		assertThat(challenge.maskedEmail()).isEqualTo("o***@projectum.com");
		String code = lastSentCode();

		ResponseEntity<LoginResponse> verified = verifyCode(challenge.challengeId(), code);

		assertThat(verified.getStatusCode().is2xxSuccessful()).isTrue();
		LoginResponse body = verified.getBody();
		assertThat(body).isNotNull();
		assertThat(body.token()).isNotBlank();
		assertThat(body.userId()).isEqualTo(recreatedOwner.getId());
		assertThat(body.roles()).containsExactly("PLATFORM_OWNER");
		assertThat(jwtService.extractRoles(body.token())).containsExactly("PLATFORM_OWNER");
		assertThat(jwtService.parseClaims(body.token())).doesNotContainKey("role");
	}

	@Test
	void codeIsAskedOnlyOncePerBrowserAndAWrongCodeIsRefused() {
		LoginResponse challenge = login(null);
		String code = lastSentCode();

		ResponseEntity<Map> wrong = restTemplate.postForEntity("/api/auth/2fa/verify",
				Map.of("challengeId", challenge.challengeId(), "code", otherCode(code)), Map.class);
		assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
		assertThat(wrong.getBody()).containsEntry("code", "TWO_FACTOR_INVALID_CODE");
		assertThat(wrong.getBody()).containsEntry("attemptsRemaining", 4);

		ResponseEntity<LoginResponse> verified = verifyCode(challenge.challengeId(), code);
		assertThat(verified.getBody().token()).isNotBlank();

		String setCookie = verified.getHeaders().getFirst(HttpHeaders.SET_COOKIE);
		assertThat(setCookie).startsWith("projectum_device=")
				.contains("HttpOnly", "SameSite=Strict", "Path=/api/auth", "Max-Age=2592000");
		String deviceCookie = setCookie.substring(0, setCookie.indexOf(';'));

		// The code is single use
		ResponseEntity<Map> reused = restTemplate.postForEntity("/api/auth/2fa/verify",
				Map.of("challengeId", challenge.challengeId(), "code", code), Map.class);
		assertThat(reused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(reused.getBody()).containsEntry("code", "TWO_FACTOR_INVALID_CHALLENGE");

		// Same browser again: straight to the JWT, no e-mail
		clearInvocations(codeSender);
		LoginResponse trusted = login(deviceCookie);
		assertThat(trusted.twoFactorRequired()).isFalse();
		assertThat(trusted.token()).isNotBlank();
		verify(codeSender, never()).sendCode(any(), anyString(), any(), any(), any());

		// After a revocation (password reset / deactivation) the browser must verify again
		trustedDeviceService.revokeAll(trusted.userId());
		LoginResponse afterRevocation = login(deviceCookie);
		assertThat(afterRevocation.twoFactorRequired()).isTrue();
		assertThat(afterRevocation.token()).isNull();
	}

	@Test
	void twoFactorEndpointsIgnoreAStaleBearerToken() {
		HttpHeaders headers = new HttpHeaders();
		headers.setBearerAuth("expired.or.invalid.jwt");

		ResponseEntity<Map> response = restTemplate.exchange("/api/auth/2fa/resend", HttpMethod.POST,
				new HttpEntity<>(Map.of("challengeId", "unknown"), headers), Map.class);

		// Reaches the controller (not "Invalid JWT" from the filter) and is refused there
		assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
		assertThat(response.getBody()).containsEntry("code", "TWO_FACTOR_INVALID_CHALLENGE");
	}

	private LoginResponse login(String deviceCookie) {
		HttpHeaders headers = new HttpHeaders();
		if (deviceCookie != null) {
			headers.put(HttpHeaders.COOKIE, List.of(deviceCookie));
		}
		ResponseEntity<LoginResponse> response = restTemplate.exchange("/api/auth/login", HttpMethod.POST,
				new HttpEntity<>(Map.of("username", OWNER_EMAIL, "password", OWNER_PASSWORD), headers),
				LoginResponse.class);
		assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
		assertThat(response.getBody()).isNotNull();
		return response.getBody();
	}

	private ResponseEntity<LoginResponse> verifyCode(String challengeId, String code) {
		return restTemplate.postForEntity("/api/auth/2fa/verify",
				Map.of("challengeId", challengeId, "code", code), LoginResponse.class);
	}

	private String lastSentCode() {
		ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
		verify(codeSender, atLeastOnce())
				.sendCode(any(), code.capture(), any(), any(), any());
		return code.getValue();
	}

	private static String otherCode(String code) {
		return code.equals("000000") ? "000001" : "000000";
	}
}
