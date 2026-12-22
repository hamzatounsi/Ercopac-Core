package com.ercopac.ercopac_tracker.crm.web;

import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.crm.domain.CrmAccount;
import com.ercopac.ercopac_tracker.crm.repository.CrmAccountRepository;
import com.ercopac.ercopac_tracker.crm.repository.CrmLeadRepository;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Business card scanner over HTTP (isolated H2, real JWTs): account detection, one-transaction
 * "account + lead" creation, duplicate prevention, duplicate e-mail warning, permissions and tenant isolation.
 */
@ActiveProfiles("staging")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "FRONTEND_BASE_URL=http://localhost:4200",
        "logging.file.name=",
        "ticketing.storage.path=target/test-uploads/tickets",
        "crm.storage.path=target/test-uploads/crm",
        "spring.datasource.url=jdbc:h2:mem:crm_card;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class CrmBusinessCardIntegrationTest {

    @Autowired TestRestTemplate rest;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired CrmAccountRepository accounts;
    @Autowired CrmLeadRepository leads;
    @Autowired JwtService jwtService;

    @MockitoBean TwoFactorCodeSender codeSender;

    Organisation orgA;
    Organisation orgB;
    String salesA;
    String salesB;
    String projectManagerA;
    CrmAccount acmeA;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        orgA = organisation("A" + suffix);
        orgB = organisation("B" + suffix);
        salesA = token(user("sales.a." + suffix + "@example.test", orgA, Role.SALES_MANAGER));
        salesB = token(user("sales.b." + suffix + "@example.test", orgB, Role.SALES_MANAGER));
        projectManagerA = token(user("pm.a." + suffix + "@example.test", orgA, Role.PROJECT_MANAGER));
        acmeA = account(orgA, "ACME Logistique SAS", "https://www.acme-logistique.fr");
        account(orgA, "Acme Logistique Services", null);
        account(orgB, "Northwind Italia S.r.l.", "northwind.it");
    }

    @Test
    void detectsAnExistingAccountByNormalisedNameOrBusinessDomain() {
        Map byName = match(salesA, orgA, "Acme logistique", null, null);
        List<Map> candidates = (List<Map>) byName.get("accounts");
        assertThat(candidates).isNotEmpty();
        assertThat(candidates.get(0)).containsEntry("id", acmeA.getId().intValue()).containsEntry("matchType", "EXACT");
        // the other "Acme Logistique ..." account is only a suggestion
        assertThat(candidates).anySatisfy(c -> assertThat(c).containsEntry("matchType", "SIMILAR"));

        Map byDomain = match(salesA, orgA, "Totally different name", null, "j.martin@acme-logistique.fr");
        assertThat((List<Map>) byDomain.get("accounts")).singleElement()
                .satisfies(c -> assertThat(c).containsEntry("id", acmeA.getId().intValue()).containsEntry("domainMatch", true));

        // a personal mailbox is never used to identify a company
        Map personal = match(salesA, orgA, "Unknown Startup", null, "someone@gmail.com");
        assertThat((List<Map>) personal.get("accounts")).isEmpty();
    }

    @Test
    void createsLeadOnTheExistingAccountWithoutDuplicatingIt() {
        long before = accounts.count();
        ResponseEntity<Map> saved = save(salesA, orgA, lead("Julie Martin", "julie.martin@acme-logistique.fr", null),
                account("Acme Logistique", "www.acme-logistique.fr"));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(saved.getBody()).containsEntry("accountCreated", false).containsEntry("accountId", acmeA.getId().intValue());
        assertThat(accounts.count()).isEqualTo(before);
    }

    @Test
    void createsTheAccountAndTheLeadTogetherThenReusesIt() {
        Map<String, Object> newAccount = account("Rossi Impianti S.p.A.", "https://rossi-impianti.it");
        newAccount.put("address", "Via Roma 12");
        newAccount.put("postalCode", "20121");
        newAccount.put("city", "Milano");
        newAccount.put("country", "Italy");
        ResponseEntity<Map> first = save(salesA, orgA, lead("Luca Rossi", "l.rossi@rossi-impianti.it", null), newAccount);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(first.getBody()).containsEntry("accountCreated", true);
        Long accountId = ((Number) first.getBody().get("accountId")).longValue();
        CrmAccount created = accounts.findById(accountId).orElseThrow();
        assertThat(created.getName()).isEqualTo("Rossi Impianti S.p.A.");
        assertThat(created.getPostalCode()).isEqualTo("20121");
        assertThat(created.getCity()).isEqualTo("Milano");
        Map leadBody = (Map) first.getBody().get("lead");
        assertThat(leadBody).containsEntry("accountId", accountId.intValue()).containsEntry("fullName", "Luca Rossi");

        // a second card from the same company, written differently, reuses the account
        ResponseEntity<Map> second = save(salesA, orgA, lead("Anna Bianchi", "anna@rossi-impianti.it", null),
                account("ROSSI IMPIANTI SPA", null));
        assertThat(second.getBody()).containsEntry("accountCreated", false).containsEntry("accountId", accountId.intValue());
        assertThat(accounts.findByOrganisation_IdAndActiveTrueOrderByNameAsc(orgA.getId()))
                .filteredOn(a -> a.getName().toLowerCase().contains("rossi")).hasSize(1);
    }

    @Test
    void failedLeadValidationDoesNotLeaveANewAccountBehind() {
        long before = accounts.count();
        Map<String, Object> badLead = lead("Paul Weber", "p.weber@weber-technik.de", null);
        badLead.put("source", "NOT_A_SOURCE");
        ResponseEntity<Map> response = save(salesA, orgA, badLead, account("Weber Technik GmbH", "weber-technik.de"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(accounts.count()).isEqualTo(before);
    }

    @Test
    void ambiguousMatchesAskTheUserToChoose() {
        account(orgA, "Delta Systems", "delta-systems.com");
        account(orgA, "Delta Systems Group", "delta-systems.com");
        ResponseEntity<Map> response = save(salesA, orgA, lead("Tom Delta", "tom@delta-systems.com", null),
                account("Delta Systems", "delta-systems.com"));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void selectedAccountIsUsedAsInTheManualForm() {
        ResponseEntity<Map> saved = save(salesA, orgA, lead("Manual Entry", null, acmeA.getId()), null);
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(saved.getBody()).containsEntry("accountCreated", false).containsEntry("accountId", acmeA.getId().intValue());
    }

    @Test
    void cardWithoutCompanyCreatesALeadWithoutAccount() {
        long accountsBefore = accounts.count();
        Map<String, Object> card = lead("No Company", null, null);
        card.put("phone", "+33 1 23 45 67 89");
        ResponseEntity<Map> saved = save(salesA, orgA, card, account("", null));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(saved.getBody()).containsEntry("accountCreated", false).containsEntry("accountId", null);
        Map lead = (Map) saved.getBody().get("lead");
        assertThat(lead).containsEntry("fullName", "No Company").containsEntry("phone", "+33 1 23 45 67 89")
                .containsEntry("email", null).containsEntry("company", null);
        assertThat(accounts.count()).isEqualTo(accountsBefore);
        // a personal mailbox is not company information either
        ResponseEntity<Map> personal = save(salesA, orgA, lead("Gmail User", "gmail.user@gmail.com", null), null);
        assertThat(personal.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(personal.getBody()).containsEntry("accountId", null);
        assertThat(accounts.count()).isEqualTo(accountsBefore);
    }

    @Test
    void cardWithoutNameGetsATitleFromWhatWasRead() {
        ResponseEntity<Map> companyOnly = save(salesA, orgA, lead(null, null, null), account("Kappa Engineering Srl", null));
        assertThat(companyOnly.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(companyOnly.getBody()).containsEntry("accountCreated", true);
        assertThat((Map) companyOnly.getBody().get("lead"))
                .containsEntry("fullName", "Business card contact - Kappa Engineering Srl").containsEntry("email", null);

        ResponseEntity<Map> emailOnly = save(salesA, orgA, lead("  ", "info@unknown-company.example", null), null);
        assertThat(emailOnly.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat((Map) emailOnly.getBody().get("lead"))
                .containsEntry("fullName", "Business card contact - info@unknown-company.example")
                .containsEntry("accountId", null);

        Map<String, Object> phoneOnly = lead(null, null, null);
        phoneOnly.put("mobile", "+39 333 123 4567");
        ResponseEntity<Map> phone = save(salesA, orgA, phoneOnly, null);
        assertThat(phone.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat((Map) phone.getBody().get("lead")).containsEntry("fullName", "Business card contact - +39 333 123 4567");
    }

    @Test
    void cardWithoutEmailOrPhoneStillCreatesTheLead() {
        ResponseEntity<Map> saved = save(salesA, orgA, lead("Marco Neri", null, null), account("Neri Costruzioni", null));
        assertThat(saved.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map lead = (Map) saved.getBody().get("lead");
        assertThat(lead).containsEntry("email", null).containsEntry("phone", null).containsEntry("mobile", null)
                .containsEntry("accountName", "Neri Costruzioni");
    }

    @Test
    void businessDomainAloneAssociatesAnExistingAccountButNeverInventsOne() {
        long accountsBefore = accounts.count();
        ResponseEntity<Map> known = save(salesA, orgA, lead("Domain Only", "d.only@acme-logistique.fr", null), null);
        assertThat(known.getBody()).containsEntry("accountId", acmeA.getId().intValue()).containsEntry("accountCreated", false);
        ResponseEntity<Map> unknown = save(salesA, orgA, lead("Other Domain", "o.d@brand-new-domain.example", null), null);
        assertThat(unknown.getBody()).containsEntry("accountId", null).containsEntry("accountCreated", false);
        assertThat(accounts.count()).isEqualTo(accountsBefore);
    }

    @Test
    void cardWithNothingUsableIsRefused() {
        Map<String, Object> empty = lead(" ", " ", null);
        empty.put("jobTitle", null);
        ResponseEntity<Map> response = save(salesA, orgA, empty, account(" ", ""));
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(leads.findByOrganisation_IdAndActiveTrueOrderByCreatedAtDesc(orgA.getId())).isEmpty();
    }

    @Test
    void repeatedSubmissionReturnsTheLeadAlreadyCreated() {
        long accountsBefore = accounts.count();
        ResponseEntity<Map> first = save(salesA, orgA, lead("Eva Rot", "eva@rot-bau.de", null), account("Rot Bau GmbH", "rot-bau.de"));
        ResponseEntity<Map> second = save(salesA, orgA, lead("Eva Rot", "eva@rot-bau.de", null), account("Rot Bau GmbH", "rot-bau.de"));
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getBody()).containsEntry("alreadyCreated", true).containsEntry("accountCreated", false);
        assertThat(((Map) second.getBody().get("lead")).get("id")).isEqualTo(((Map) first.getBody().get("lead")).get("id"));
        assertThat(leads.findByOrganisation_IdAndActiveTrueOrderByCreatedAtDesc(orgA.getId())).hasSize(1);
        assertThat(accounts.count()).isEqualTo(accountsBefore + 1);

        // a card without a company is protected too
        save(salesA, orgA, lead(null, "solo@unknown.example", null), null);
        ResponseEntity<Map> again = save(salesA, orgA, lead(null, "solo@unknown.example", null), null);
        assertThat(again.getBody()).containsEntry("alreadyCreated", true);
        assertThat(leads.findByOrganisation_IdAndActiveTrueOrderByCreatedAtDesc(orgA.getId())).hasSize(2);
    }

    @Test
    void incompleteLeadCanBeCompletedLaterWhileManualCreationStillRequiresAnAccount() {
        Map lead = (Map) save(salesA, orgA, lead("Later Completed", null, null), null).getBody().get("lead");
        String leadUrl = "/api/crm/organisations/" + orgA.getId() + "/leads/" + lead.get("id");
        Map<String, Object> edit = new HashMap<>(lead);
        edit.put("phone", "+33 6 00 00 00 00");
        ResponseEntity<Map> stillNoAccount = rest.exchange(leadUrl, HttpMethod.PUT, auth(salesA, edit), Map.class);
        assertThat(stillNoAccount.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(stillNoAccount.getBody()).containsEntry("phone", "+33 6 00 00 00 00").containsEntry("accountId", null);

        edit.put("accountId", acmeA.getId());
        ResponseEntity<Map> withAccount = rest.exchange(leadUrl, HttpMethod.PUT, auth(salesA, edit), Map.class);
        assertThat(withAccount.getBody()).containsEntry("accountId", acmeA.getId().intValue());
        // once attached, the account cannot be removed again
        edit.put("accountId", null);
        assertThat(rest.exchange(leadUrl, HttpMethod.PUT, auth(salesA, edit), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        // manual lead creation is unchanged: an account is required
        assertThat(rest.exchange("/api/crm/organisations/" + orgA.getId() + "/leads", HttpMethod.POST,
                auth(salesA, lead("Manual Without Account", "m@example.test", null)), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void warnsAboutLeadsAlreadyUsingTheEmail() {
        save(salesA, orgA, lead("Julie Martin", "julie.martin@acme-logistique.fr", acmeA.getId()), null);
        Map result = match(salesA, orgA, null, null, "JULIE.MARTIN@acme-logistique.fr");
        assertThat((List<Map>) result.get("duplicateLeads")).singleElement()
                .satisfies(l -> assertThat(l).containsEntry("fullName", "Julie Martin"));
        // another organisation does not see it
        assertThat((List<Map>) match(salesB, orgB, null, null, "julie.martin@acme-logistique.fr").get("duplicateLeads")).isEmpty();
    }

    @Test
    void organisationsAndPermissionsAreEnforced() {
        // org B never sees org A's accounts
        assertThat((List<Map>) match(salesB, orgB, "Acme Logistique", null, null).get("accounts")).isEmpty();
        // org B cannot address org A
        assertThat(rest.exchange(matchUrl(orgA, "Acme", null, null), HttpMethod.GET, auth(salesB, null), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(save(salesB, orgA, lead("Intruder", null, acmeA.getId()), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // org B cannot attach a lead to org A's account through its own organisation either
        assertThat(save(salesB, orgB, lead("Intruder", null, acmeA.getId()), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // a user without CRM rights cannot use the scanner endpoints
        assertThat(rest.exchange(matchUrl(orgA, "Acme", null, null), HttpMethod.GET, auth(projectManagerA, null), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(save(projectManagerA, orgA, lead("No rights", null, acmeA.getId()), null).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(leads.findByOrganisation_IdAndActiveTrueOrderByCreatedAtDesc(orgA.getId())).isEmpty();
    }

    // ---------------------------------------------------------------- helpers

    private Map match(String token, Organisation org, String company, String website, String email) {
        ResponseEntity<Map> response = rest.exchange(matchUrl(org, company, website, email), HttpMethod.GET, auth(token, null), Map.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private String matchUrl(Organisation org, String company, String website, String email) {
        StringBuilder url = new StringBuilder("/api/crm/organisations/" + org.getId() + "/business-card/match?x=1");
        if (company != null) url.append("&company=").append(company);
        if (website != null) url.append("&website=").append(website);
        if (email != null) url.append("&email=").append(email);
        return url.toString();
    }

    private ResponseEntity<Map> save(String token, Organisation org, Map<String, Object> lead, Map<String, Object> account) {
        Map<String, Object> body = new HashMap<>();
        body.put("lead", lead);
        body.put("account", account);
        return rest.exchange("/api/crm/organisations/" + org.getId() + "/business-card/leads", HttpMethod.POST,
                auth(token, body), Map.class);
    }

    private Map<String, Object> lead(String fullName, String email, Long accountId) {
        Map<String, Object> lead = new HashMap<>();
        lead.put("fullName", fullName);
        lead.put("email", email);
        lead.put("accountId", accountId);
        lead.put("jobTitle", "Purchasing manager");
        lead.put("source", "TRADE_FAIR");
        lead.put("status", "NOT_CONTACTED");
        return lead;
    }

    private Map<String, Object> account(String name, String website) {
        Map<String, Object> account = new HashMap<>();
        account.put("name", name);
        account.put("website", website);
        return account;
    }

    private HttpEntity<Object> auth(String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    private Organisation organisation(String code) {
        Organisation o = new Organisation();
        o.setName("Org " + code);
        o.setCode(code);
        return organisations.save(o);
    }

    private CrmAccount account(Organisation organisation, String name, String website) {
        CrmAccount account = new CrmAccount();
        account.setOrganisation(organisation);
        account.setName(name);
        account.setWebsite(website);
        return accounts.save(account);
    }

    private AppUser user(String email, Organisation organisation, Role role) {
        AppUser user = new AppUser("User " + email, email, "{noop}unused", role);
        user.setOrganisation(organisation);
        return users.save(user);
    }

    private String token(AppUser user) {
        return jwtService.generateToken(user.getId(), user.getEmail(), user.getFullName(),
                user.getRoles().stream().map(Enum::name).sorted().toList(), user.getOrganisation().getId(),
                user.getOrganisation().getName(), user.getUserType().name(), user.getAuthVersion(), 3_600_000L);
    }
}
