package com.ercopac.ercopac_tracker.crm.service;

import com.ercopac.ercopac_tracker.crm.domain.CrmAccount;
import com.ercopac.ercopac_tracker.crm.domain.CrmLead;
import com.ercopac.ercopac_tracker.crm.dto.CrmAccountDto;
import com.ercopac.ercopac_tracker.crm.dto.CrmBusinessCardDtos.*;
import com.ercopac.ercopac_tracker.crm.dto.CrmLeadDto;
import com.ercopac.ercopac_tracker.crm.repository.CrmAccountRepository;
import com.ercopac.ercopac_tracker.crm.repository.CrmLeadRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Account detection and the "lead + account" save used by the business card scanner.
 * Lead and account creation reuse {@link CrmService} so validation, tenant checks and
 * activity logging stay identical to the manual forms; everything runs in one transaction.
 */
@Service
@Transactional
public class CrmBusinessCardService {

    private final CrmService crm;
    private final CrmAccountRepository accountRepo;
    private final CrmLeadRepository leadRepo;

    public CrmBusinessCardService(CrmService crm, CrmAccountRepository accountRepo, CrmLeadRepository leadRepo) {
        this.crm = crm;
        this.accountRepo = accountRepo;
        this.leadRepo = leadRepo;
    }

    @Transactional(readOnly = true)
    public MatchResult match(Long requestedOrganisationId, String company, String website, String email) {
        Long organisationId = crm.accessibleOrganisationId(requestedOrganisationId);
        List<AccountCandidate> accounts = candidates(organisationId, company, website, email, true);
        List<DuplicateLead> duplicates = duplicateLeads(organisationId, email);
        return new MatchResult(accounts, duplicates);
    }

    /** Repeated submissions of the same card within this window return the lead already created. */
    static final Duration RESUBMISSION_WINDOW = Duration.ofMinutes(2);
    private static final int MAX_NAME_LENGTH = 150;

    /**
     * Saves what was read from the card. Missing fields stay empty: nothing is guessed. The account is reused
     * when one matches, created when the company name is known, and left empty when the company is unknown.
     */
    public SaveResult createLead(Long requestedOrganisationId, SaveRequest request) {
        Long organisationId = crm.accessibleOrganisationId(requestedOrganisationId);
        if (request == null || request.lead() == null) throw badRequest("Lead details are required.");
        CrmLeadDto lead = request.lead();
        CrmAccountDto account = request.account();
        String companyName = account == null ? null : trim(account.name());
        String website = account == null ? null : trim(account.website());
        lead.setFullName(trim(lead.getFullName()));
        lead.setEmail(trim(lead.getEmail()));
        lead.setPhone(trim(lead.getPhone()));
        lead.setMobile(trim(lead.getMobile()));

        if (lead.getFullName() == null && lead.getAccountId() == null && companyName == null && website == null
                && lead.getEmail() == null && lead.getPhone() == null && lead.getMobile() == null) {
            throw badRequest("Nothing usable was read from the card. Enter at least a name, a company, an e-mail or a phone number.");
        }
        if (lead.getFullName() == null) lead.setFullName(fallbackTitle(lead, companyName, website));

        // Double tap or network retry: return the lead created a moment ago instead of a second copy.
        CrmLeadDto existing = recentDuplicate(organisationId, lead, companyName);
        if (existing != null) {
            return new SaveResult(existing, existing.getAccountId(), existing.getAccountName(), false, true);
        }

        boolean created = false;
        if (lead.getAccountId() == null) {
            // Re-check at save time: someone may have created the account since the scan.
            List<AccountCandidate> exact = candidates(organisationId, companyName, website, lead.getEmail(), false);
            if (exact.size() > 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Several existing accounts match this company. Select the correct account.");
            }
            if (exact.size() == 1) {
                lead.setAccountId(exact.get(0).id());
            } else if (hasUsableCompanyName(companyName)) {
                lead.setAccountId(crm.createAccount(organisationId, account).id());
                created = true;
            }
            // Otherwise the company is unknown: the lead is saved without an account.
        }
        CrmLeadDto saved = crm.createLead(organisationId, lead, true);
        return new SaveResult(saved, saved.getAccountId(), saved.getAccountName(), created, false);
    }

    /** Title used when the card has no readable name: built only from what the card does show. */
    private String fallbackTitle(CrmLeadDto lead, String companyName, String website) {
        String reference = firstNonNull(hasUsableCompanyName(companyName) ? companyName : null, lead.getEmail(),
                lead.getPhone(), lead.getMobile(), website);
        if (reference == null && lead.getAccountId() != null) reference = "account #" + lead.getAccountId();
        String title = "Business card contact - " + reference;
        return title.length() > MAX_NAME_LENGTH ? title.substring(0, MAX_NAME_LENGTH) : title;
    }

    private CrmLeadDto recentDuplicate(Long organisationId, CrmLeadDto lead, String companyName) {
        LocalDateTime since = LocalDateTime.now().minus(RESUBMISSION_WINDOW);
        String company = CrmAccountMatcher.normalizeName(companyName);
        for (CrmLead candidate : leadRepo.findByOrganisation_IdAndFullNameIgnoreCaseAndCreatedAtAfter(
                organisationId, lead.getFullName(), since)) {
            if (!candidate.isActive()
                    || !sameText(candidate.getEmail(), lead.getEmail())
                    || !sameText(candidate.getPhone(), lead.getPhone())
                    || !sameText(candidate.getMobile(), lead.getMobile())) continue;
            Long candidateAccountId = candidate.getAccount() == null ? null : candidate.getAccount().getId();
            boolean sameAccount = lead.getAccountId() != null
                    ? lead.getAccountId().equals(candidateAccountId)
                    : company.isEmpty() ? candidateAccountId == null
                    : company.equals(CrmAccountMatcher.normalizeName(candidate.getCompany()));
            if (sameAccount) return crm.getLead(organisationId, candidate.getId());
        }
        return null;
    }

    private static boolean hasUsableCompanyName(String companyName) {
        return CrmAccountMatcher.normalizeName(companyName).replace(" ", "").length() >= 2;
    }

    private static boolean sameText(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b == null ? "" : b);
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String firstNonNull(String... values) {
        for (String value : values) if (value != null) return value;
        return null;
    }

    private List<AccountCandidate> candidates(Long organisationId, String company, String website, String email,
                                              boolean includeSimilar) {
        String name = CrmAccountMatcher.normalizeName(company);
        String domain = CrmAccountMatcher.businessDomain(website, email);
        if (name.isEmpty() && domain == null) return List.of();
        List<AccountCandidate> result = new ArrayList<>();
        for (CrmAccount account : accountRepo.findByOrganisation_IdAndActiveTrueOrderByNameAsc(organisationId)) {
            String accountName = CrmAccountMatcher.normalizeName(account.getName());
            String accountDomain = CrmAccountMatcher.domain(account.getWebsite());
            boolean nameMatch = !name.isEmpty() && name.equals(accountName);
            boolean domainMatch = domain != null && !CrmAccountMatcher.isPersonalDomain(accountDomain)
                    && CrmAccountMatcher.sameDomain(domain, accountDomain);
            MatchType type;
            if (nameMatch || domainMatch) type = MatchType.EXACT;
            else if (includeSimilar && CrmAccountMatcher.similarNames(name, accountName)) type = MatchType.SIMILAR;
            else continue;
            result.add(new AccountCandidate(account.getId(), account.getName(), account.getWebsite(), account.getCity(),
                    account.getCountry(), type, nameMatch, domainMatch));
        }
        result.sort(Comparator.comparing(AccountCandidate::matchType)
                .thenComparing(candidate -> !(candidate.nameMatch() && candidate.domainMatch())));
        return result;
    }

    private List<DuplicateLead> duplicateLeads(Long organisationId, String email) {
        if (email == null || email.isBlank()) return List.of();
        return leadRepo.findByOrganisation_IdAndEmailIgnoreCaseAndActiveTrue(organisationId, email.trim()).stream()
                .map(lead -> new DuplicateLead(lead.getId(), lead.getFullName(),
                        lead.getAccount() != null ? lead.getAccount().getName() : lead.getCompany()))
                .toList();
    }

    private ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
