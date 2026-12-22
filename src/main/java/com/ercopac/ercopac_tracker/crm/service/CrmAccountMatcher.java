package com.ercopac.ercopac_tracker.crm.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Normalisation rules used to recognise an existing CRM account from a business card:
 * company names without accents, punctuation or legal forms, and business web domains
 * (personal mailbox providers are never treated as a company identifier).
 */
public final class CrmAccountMatcher {

    private static final Set<String> LEGAL_FORMS = Set.of(
            "gmbh", "mbh", "ag", "kg", "ohg", "ug", "gbr", "ev", "co", "cie", "company",
            "sa", "sas", "sasu", "sarl", "eurl", "sci", "snc", "scs",
            "srl", "srls", "spa", "sapa", "ss",
            "ltd", "limited", "llc", "llp", "inc", "incorporated", "corp", "corporation", "plc",
            "bv", "nv", "ab", "oy", "as", "sl", "slu", "the", "and", "et", "und", "e");

    private static final Set<String> PERSONAL_DOMAINS = Set.of(
            "gmail.com", "googlemail.com", "icloud.com", "me.com", "mac.com", "aol.com", "msn.com",
            "mail.com", "gmx.com", "gmx.net", "gmx.de", "gmx.at", "gmx.ch", "gmx.fr", "web.de", "t-online.de",
            "freenet.de", "orange.fr", "wanadoo.fr", "free.fr", "laposte.net", "sfr.fr", "neuf.fr", "bbox.fr",
            "libero.it", "virgilio.it", "tiscali.it", "alice.it", "tim.it", "proton.me", "protonmail.com",
            "pm.me", "tutanota.com", "zoho.com", "bluewin.ch", "hispeed.ch");

    /** Provider names whose every country domain is personal mail (yahoo.fr, hotmail.it, outlook.de...). */
    private static final Set<String> PERSONAL_PROVIDERS = Set.of("yahoo", "ymail", "hotmail", "outlook", "live", "yandex");

    private CrmAccountMatcher() {}

    /** "ACME Logistique S.A.S." and "Acme logistique" both give "acmelogistique". Empty when nothing usable remains. */
    public static String normalizeName(String value) {
        if (value == null) return "";
        String plain = Normalizer.normalize(value, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replace("&", " and ")
                .replaceAll("[.'’`]", "")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        if (plain.isEmpty()) return "";
        String[] tokens = plain.split(" ");
        String withoutLegalForms = Arrays.stream(tokens)
                .filter(token -> !LEGAL_FORMS.contains(token))
                .collect(Collectors.joining());
        return withoutLegalForms.isEmpty() ? String.join("", tokens) : withoutLegalForms;
    }

    /** Host of a website or e-mail address ("https://www.acme.fr/contact" → "acme.fr"), or null. */
    public static String domain(String websiteOrEmail) {
        if (websiteOrEmail == null) return null;
        String value = websiteOrEmail.trim().toLowerCase(Locale.ROOT);
        int at = value.lastIndexOf('@');
        if (at >= 0) value = value.substring(at + 1);
        value = value.replaceFirst("^[a-z][a-z0-9+.-]*://", "");
        value = value.split("[/?#:\\s]", 2)[0];
        if (value.startsWith("www.")) value = value.substring(4);
        while (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        if (!value.matches("[a-z0-9-]+(\\.[a-z0-9-]+)+")) return null;
        return value;
    }

    public static boolean isPersonalDomain(String domain) {
        if (domain == null) return false;
        if (PERSONAL_DOMAINS.contains(domain)) return true;
        String provider = domain.split("\\.", 2)[0];
        return PERSONAL_PROVIDERS.contains(provider);
    }

    /** The domain that identifies the company: its website first, otherwise the e-mail domain unless it is personal mail. */
    public static String businessDomain(String website, String email) {
        String fromWebsite = domain(website);
        if (fromWebsite != null && !isPersonalDomain(fromWebsite)) return fromWebsite;
        String fromEmail = domain(email);
        return fromEmail != null && !isPersonalDomain(fromEmail) ? fromEmail : null;
    }

    public static boolean sameDomain(String a, String b) {
        if (a == null || b == null) return false;
        return a.equals(b) || a.endsWith("." + b) || b.endsWith("." + a);
    }

    /** One name contains the other: a hint for the user, never an automatic match. */
    public static boolean similarNames(String normalizedA, String normalizedB) {
        if (normalizedA.length() < 4 || normalizedB.length() < 4) return false;
        return normalizedA.contains(normalizedB) || normalizedB.contains(normalizedA);
    }
}
