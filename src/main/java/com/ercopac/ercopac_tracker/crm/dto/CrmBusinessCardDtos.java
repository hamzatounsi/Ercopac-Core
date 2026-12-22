package com.ercopac.ercopac_tracker.crm.dto;

import java.util.List;

/** Requests and responses of the business card scanner (the OCR itself runs in the browser). */
public final class CrmBusinessCardDtos {
    private CrmBusinessCardDtos() {}

    /** EXACT: same normalised name or same business domain (safe to select). SIMILAR: one name contains the other. */
    public enum MatchType { EXACT, SIMILAR }

    public record AccountCandidate(Long id, String name, String website, String city, String country,
                                   MatchType matchType, boolean nameMatch, boolean domainMatch) {}

    public record DuplicateLead(Long id, String fullName, String accountName) {}

    public record MatchResult(List<AccountCandidate> accounts, List<DuplicateLead> duplicateLeads) {}

    /**
     * lead.accountId set: use that account. Otherwise account carries the company read from the card; without a
     * readable company the lead is saved without an account (it can be completed later).
     */
    public record SaveRequest(CrmLeadDto lead, CrmAccountDto account) {}

    /** alreadyCreated: the same card was just saved (repeated submission); the existing lead is returned. */
    public record SaveResult(CrmLeadDto lead, Long accountId, String accountName, boolean accountCreated,
                             boolean alreadyCreated) {}
}
