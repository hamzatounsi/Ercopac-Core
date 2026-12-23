package com.ercopac.ercopac_tracker.crm.service;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CrmAccountMatcherTest {

    @Test
    void namesIgnoreCaseAccentsPunctuationAndLegalForms() {
        assertThat(CrmAccountMatcher.normalizeName("ACME Logistique S.A.S."))
                .isEqualTo(CrmAccountMatcher.normalizeName("Acme logistique"))
                .isEqualTo("acmelogistique");
        assertThat(CrmAccountMatcher.normalizeName("Müller & Söhne GmbH")).isEqualTo(CrmAccountMatcher.normalizeName("Muller und Sohne"));
        assertThat(CrmAccountMatcher.normalizeName("Rossi Impianti S.p.A.")).isEqualTo("rossiimpianti");
        assertThat(CrmAccountMatcher.normalizeName("Northwind Ltd.")).isEqualTo("northwind");
        // a name made only of legal words is kept rather than emptied
        assertThat(CrmAccountMatcher.normalizeName("SA")).isEqualTo("sa");
        assertThat(CrmAccountMatcher.normalizeName("  ")).isEmpty();
    }

    @Test
    void domainsComeFromWebsitesAndEmails() {
        assertThat(CrmAccountMatcher.domain("https://www.Acme.fr/contact?x=1")).isEqualTo("acme.fr");
        assertThat(CrmAccountMatcher.domain("www.acme.de")).isEqualTo("acme.de");
        assertThat(CrmAccountMatcher.domain("j.doe@sales.acme.it")).isEqualTo("sales.acme.it");
        assertThat(CrmAccountMatcher.domain("not a domain")).isNull();
        assertThat(CrmAccountMatcher.sameDomain("sales.acme.it", "acme.it")).isTrue();
        assertThat(CrmAccountMatcher.sameDomain("acme.it", "notacme.it")).isFalse();
    }

    @Test
    void personalMailboxesAreNeverCompanyIdentifiers() {
        assertThat(CrmAccountMatcher.businessDomain(null, "jane@gmail.com")).isNull();
        assertThat(CrmAccountMatcher.businessDomain(null, "luca@libero.it")).isNull();
        assertThat(CrmAccountMatcher.businessDomain(null, "marie@yahoo.fr")).isNull();
        assertThat(CrmAccountMatcher.businessDomain(null, "max@hotmail.de")).isNull();
        assertThat(CrmAccountMatcher.businessDomain("www.acme.fr", "marie@gmail.com")).isEqualTo("acme.fr");
        assertThat(CrmAccountMatcher.businessDomain(null, "marie@acme.fr")).isEqualTo("acme.fr");
    }

    @Test
    void similarNamesNeedMeaningfulLength() {
        assertThat(CrmAccountMatcher.similarNames("acmelogistique", "acme")).isTrue();
        assertThat(CrmAccountMatcher.similarNames("abc", "abcdef")).isFalse();
    }
}
