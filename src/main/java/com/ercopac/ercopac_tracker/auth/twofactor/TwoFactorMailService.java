package com.ercopac.ercopac_tracker.auth.twofactor;

import com.ercopac.ercopac_tracker.notifications.service.ProjectumMailService;
import com.ercopac.ercopac_tracker.user.AppUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Set;

/**
 * Sends the sign-in code by e-mail, in the user's preferred language (English when unset or
 * unsupported). Texts live in mail/two-factor*.properties.
 *
 * In the dev profile only, auth.two-factor.log-code-in-dev=true writes the code to the console
 * instead, because the development fixtures use addresses that cannot receive mail.
 */
@Service
public class TwoFactorMailService implements TwoFactorCodeSender {

    private static final Logger log = LoggerFactory.getLogger(TwoFactorMailService.class);

    /** Same codes as the frontend (core/i18n/languages.ts). */
    static final Set<String> SUPPORTED_LANGUAGES = Set.of("en", "fr", "de", "ar", "it", "es", "pt", "tr", "nl", "zh");
    private static final Set<String> RTL_LANGUAGES = Set.of("ar");
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC);

    private final ProjectumMailService mailService;
    private final boolean logCodes;
    private final long trustedDeviceDays;
    private final Clock clock;
    private final ResourceBundleMessageSource messages;

    @Autowired
    public TwoFactorMailService(
            ProjectumMailService mailService,
            Environment environment,
            @Value("${auth.two-factor.log-code-in-dev:false}") boolean logCodeInDev,
            @Value("${auth.two-factor.trusted-device-days:30}") long trustedDeviceDays
    ) {
        this(mailService, logCodeInDev && isDevProfile(environment), trustedDeviceDays, Clock.systemUTC());

        if (logCodeInDev && !isDevProfile(environment)) {
            log.warn("auth.two-factor.log-code-in-dev is ignored outside the dev profile; codes are e-mailed");
        }
        if (!logCodes && !mailService.isDeliveryEnabled()) {
            log.warn("app.mail.delivery-enabled=false: sign-in codes cannot be delivered, "
                    + "so nobody can sign in from a new browser");
        }
    }

    TwoFactorMailService(ProjectumMailService mailService, boolean logCodes, long trustedDeviceDays, Clock clock) {
        this.mailService = mailService;
        this.logCodes = logCodes;
        this.trustedDeviceDays = trustedDeviceDays;
        this.clock = clock;
        this.messages = new ResourceBundleMessageSource();
        this.messages.setBasename("mail/two-factor");
        this.messages.setDefaultEncoding("UTF-8");
        this.messages.setFallbackToSystemLocale(false);
        // Every text goes through MessageFormat, so an apostrophe is always written '' in the files
        this.messages.setAlwaysUseMessageFormat(true);
    }

    @Override
    public void sendCode(AppUser user, String code, Duration validity, String ipAddress, String userAgent) {
        if (logCodes) {
            log.warn("[DEV ONLY] Sign-in code for {}: {} (not e-mailed)", user.getEmail(), code);
            return;
        }

        Email email = render(user, code, validity, ipAddress, userAgent);
        mailService.sendHtml(user.getEmail(), email.subject(), email.text(), email.html());
    }

    record Email(String subject, String text, String html) {}

    Email render(AppUser user, String code, Duration validity, String ipAddress, String userAgent) {
        String language = language(user.getPreferredLanguage());
        Locale locale = Locale.forLanguageTag(language);

        long minutes = Math.max(1, (validity.toSeconds() + 59) / 60);
        String device = DeviceLabels.describe(userAgent);
        String ip = ipAddress == null || ipAddress.isBlank() ? "?" : ipAddress;
        String time = TIME_FORMAT.format(clock.instant());

        String subject = text("subject", locale);
        String greeting = text("greeting", locale, user.getFullName());
        String intro = text("intro", locale);
        String validityLine = text("validity", locale, minutes);
        String trustLine = text("trust", locale, trustedDeviceDays);
        String context = text("context", locale, device, ip, time);
        String notYou = text("notYou", locale);
        String neverShare = text("neverShare", locale);

        String plain = String.join("\n",
                greeting, "", intro, "", "    " + code, "",
                validityLine, trustLine, "", context, "", notYou, neverShare, "", "Projectum");

        String dir = RTL_LANGUAGES.contains(language) ? "rtl" : "ltr";
        String html = """
                <!doctype html>
                <html lang="%s" dir="%s">
                <body style="margin:0;padding:24px;background:#f4f6f8;font-family:Arial,Helvetica,sans-serif;color:#1f2933;">
                  <table role="presentation" width="100%%" cellpadding="0" cellspacing="0">
                    <tr><td align="center">
                      <table role="presentation" width="480" cellpadding="0" cellspacing="0"
                             style="max-width:480px;background:#ffffff;border-radius:8px;padding:32px;">
                        <tr><td style="font-size:20px;font-weight:bold;padding-bottom:16px;">Projectum</td></tr>
                        <tr><td style="font-size:15px;padding-bottom:8px;">%s</td></tr>
                        <tr><td style="font-size:15px;padding-bottom:16px;">%s</td></tr>
                        <tr><td dir="ltr" align="center" style="font-family:'Courier New',monospace;font-size:32px;font-weight:bold;letter-spacing:8px;background:#eef2f7;border-radius:6px;padding:16px;">%s</td></tr>
                        <tr><td style="font-size:14px;padding-top:16px;">%s<br>%s</td></tr>
                        <tr><td style="font-size:13px;color:#52606d;padding-top:16px;">%s</td></tr>
                        <tr><td style="font-size:13px;color:#52606d;padding-top:16px;border-top:1px solid #e4e7eb;margin-top:16px;">%s<br>%s</td></tr>
                      </table>
                    </td></tr>
                  </table>
                </body>
                </html>
                """.formatted(language, dir,
                escape(greeting), escape(intro), escape(code),
                escape(validityLine), escape(trustLine), escape(context),
                escape(notYou), escape(neverShare));

        return new Email(subject, plain, html);
    }

    /** "fr", "fr-FR" and "FR" all mean French; anything unsupported falls back to English. */
    static String language(String preferredLanguage) {
        if (preferredLanguage == null || preferredLanguage.isBlank()) {
            return "en";
        }
        String language = preferredLanguage.trim().toLowerCase(Locale.ROOT).split("[-_]")[0];
        return SUPPORTED_LANGUAGES.contains(language) ? language : "en";
    }

    private String text(String key, Locale locale, Object... args) {
        return messages.getMessage("twoFactor." + key, args, locale);
    }

    private static String escape(String value) {
        return HtmlUtils.htmlEscape(value == null ? "" : value, "UTF-8");
    }

    private static boolean isDevProfile(Environment environment) {
        return environment.acceptsProfiles(Profiles.of("dev"));
    }
}
