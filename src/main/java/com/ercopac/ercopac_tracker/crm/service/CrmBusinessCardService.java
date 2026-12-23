package com.ercopac.ercopac_tracker.crm.service;

import com.ercopac.ercopac_tracker.crm.domain.CrmAccount;
import com.ercopac.ercopac_tracker.crm.dto.CrmAccountDto;
import com.ercopac.ercopac_tracker.crm.dto.CrmBusinessCardDtos.*;
import com.ercopac.ercopac_tracker.crm.dto.CrmLeadDto;
import com.ercopac.ercopac_tracker.crm.repository.CrmAccountRepository;
import com.ercopac.ercopac_tracker.crm.repository.CrmLeadRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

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

    public SaveResult createLead(Long requestedOrganisationId, SaveRequest request) {
        Long organisationId = crm.accessibleOrganisationId(requestedOrganisationId);
        if (request == null || request.lead() == null) throw badRequest("Lead details are required.");
        CrmLeadDto lead = request.lead();
        if (lead.getFullName() == null || lead.getFullName().isBlank()) throw badRequest("Lead name is required.");

        boolean created = false;
        if (lead.getAccountId() == null) {
            CrmAccountDto account = request.account();
            if (account == null || account.name() == null || account.name().isBlank()) {
                throw badRequest("Select an account or enter the company name.");
            }
            // Re-check at save time: someone may have created the account since the scan.
            List<AccountCandidate> exact = candidates(organisationId, account.name(), account.website(), lead.getEmail(), false);
            if (exact.size() > 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Several existing accounts match this company. Select the correct account.");
            }
            if (exact.size() == 1) {
                lead.setAccountId(exact.get(0).id());
            } else {
                lead.setAccountId(crm.createAccount(organisationId, account).id());
                created = true;
            }
        }
        CrmLeadDto saved = crm.createLead(organisationId, lead);
        return new SaveResult(saved, saved.getAccountId(), saved.getAccountName(), created);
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
