package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorMailService.Email;
import com.ercopac.ercopac_tracker.notifications.service.ProjectumMailService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TwoFactorMailServiceTest {

    private static final String CHROME_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36";

    @Mock ProjectumMailService mailService;

    private TwoFactorMailService service;
    private AppUser user;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-28T10:05:00Z"), ZoneOffset.UTC);
        service = new TwoFactorMailService(mailService, false, 30, clock);
        user = new AppUser("Sara Ben Ali", "sara@example.com", "hash", Role.EMPLOYEE);
    }

    @Test
    void sendsAnHtmlAndTextEmailWithTheCodeToTheUser() {
        service.sendCode(user, "042517", Duration.ofMinutes(10), "10.0.0.1", CHROME_WINDOWS);

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(mailService).sendHtml(eq("sara@example.com"), eq("Your Projectum sign-in code"), text.capture(), html.capture());

        assertThat(text.getValue())
                .contains("Hello SARA BEN ALI,", "042517", "expires in 10 minutes", "trusted for 30 days",
                        "Chrome · Windows", "10.0.0.1", "2026-11-28 10:05 UTC", "If this wasn't you");
        assertThat(html.getValue()).contains("042517", "lang=\"en\"", "dir=\"ltr\"", "wasn&#39;t");
    }

    @Test
    void codeIsNeverInTheSubject() {
        Email email = service.render(user, "042517", Duration.ofMinutes(10), null, null);

        assertThat(email.subject()).doesNotContain("042517");
    }

    @Test
    void usesThePreferredLanguage() {
        user.setPreferredLanguage("fr");

        Email email = service.render(user, "042517", Duration.ofMinutes(10), "10.0.0.1", CHROME_WINDOWS);

        assertThat(email.subject()).isEqualTo("Votre code de connexion Projectum");
        assertThat(email.text()).contains("Bonjour SARA BEN ALI,", "qu'une seule fois", "10 minutes");
    }

    @Test
    void arabicIsRightToLeftButTheCodeStaysLeftToRight() {
        user.setPreferredLanguage("ar");

        Email email = service.render(user, "042517", Duration.ofMinutes(10), null, null);

        assertThat(email.html()).contains("lang=\"ar\"", "dir=\"rtl\"", "dir=\"ltr\" align=\"center\"");
        assertThat(email.subject()).contains("Projectum");
    }

    @Test
    void unsupportedOrMissingLanguageFallsBackToEnglish() {
        user.setPreferredLanguage("xx");
        assertThat(service.render(user, "1", Duration.ofMinutes(10), null, null).subject())
                .isEqualTo("Your Projectum sign-in code");

        user.setPreferredLanguage(null);
        assertThat(service.render(user, "1", Duration.ofMinutes(10), null, null).subject())
                .isEqualTo("Your Projectum sign-in code");

        assertThat(TwoFactorMailService.language("FR-fr")).isEqualTo("fr");
        assertThat(TwoFactorMailService.language("zh_CN")).isEqualTo("zh");
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "fr", "de", "ar", "it", "es", "pt", "tr", "nl", "zh"})
    void everyLanguageRendersWithoutLeftoverPlaceholders(String language) {
        user.setPreferredLanguage(language);

        Email email = service.render(user, "042517", Duration.ofMinutes(10), "10.0.0.1", CHROME_WINDOWS);

        assertThat(email.subject()).isNotBlank();
        assertThat(email.text()).contains("042517", "SARA BEN ALI", "10.0.0.1").doesNotContain("{", "}", "''");
        if (!language.equals("en")) {
            assertThat(email.subject()).isNotEqualTo("Your Projectum sign-in code");
        }
    }

    @Test
    void userSuppliedValuesAreEscapedInTheHtml() {
        user.setFullName("<script>alert(1)</script>");

        Email email = service.render(user, "042517", Duration.ofMinutes(10), "10.0.0.1", "<img src=x>");

        assertThat(email.html()).doesNotContain("<script>", "<img").contains("&lt;SCRIPT&gt;");
    }

    @Test
    void devModeLogsTheCodeInsteadOfSendingIt() {
        TwoFactorMailService dev = new TwoFactorMailService(mailService, true, 30, Clock.systemUTC());

        dev.sendCode(user, "042517", Duration.ofMinutes(10), null, null);

        verify(mailService, never()).sendHtml(anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void theDevFlagIsIgnoredOutsideTheDevProfile() {
        MockEnvironment staging = new MockEnvironment();
        staging.setActiveProfiles("staging");
        TwoFactorMailService fromSpring = new TwoFactorMailService(mailService, staging, true, 30);

        fromSpring.sendCode(user, "042517", Duration.ofMinutes(10), null, null);

        verify(mailService).sendHtml(eq("sara@example.com"), anyString(), any(), any());
    }

    @Test
    void theDevFlagLogsInTheDevProfile() {
        MockEnvironment dev = new MockEnvironment();
        dev.setActiveProfiles("dev");
        TwoFactorMailService fromSpring = new TwoFactorMailService(mailService, dev, true, 30);

        fromSpring.sendCode(user, "042517", Duration.ofMinutes(10), null, null);

        verifyNoInteractions(mailService);
    }

    @Test
    void deviceLabelsAreShortAndReadable() {
        assertThat(DeviceLabels.describe(CHROME_WINDOWS)).isEqualTo("Chrome · Windows");
        assertThat(DeviceLabels.describe(
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_4) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"))
                .isEqualTo("Safari · macOS");
        assertThat(DeviceLabels.describe(
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"))
                .isEqualTo("Chrome · Android");
        assertThat(DeviceLabels.describe(
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36 Edg/124.0"))
                .isEqualTo("Edge · Windows");
        assertThat(DeviceLabels.describe("Mozilla/5.0 (X11; Linux x86_64; rv:125.0) Gecko/20100101 Firefox/125.0"))
                .isEqualTo("Firefox · Linux");
        assertThat(DeviceLabels.describe(null)).isEqualTo("?");
    }
}
