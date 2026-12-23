package com.ercopac.ercopac_tracker.crm.web;

import com.ercopac.ercopac_tracker.crm.dto.CrmBusinessCardDtos.MatchResult;
import com.ercopac.ercopac_tracker.crm.dto.CrmBusinessCardDtos.SaveRequest;
import com.ercopac.ercopac_tracker.crm.dto.CrmBusinessCardDtos.SaveResult;
import com.ercopac.ercopac_tracker.crm.service.CrmBusinessCardService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * Business card scanner endpoints. The card image never reaches the server: the browser runs the OCR
 * and only sends the reviewed text fields. Covered by the /api/crm/** rule in SecurityConfig.
 */
@RestController
@RequestMapping("/api/crm/organisations/{orgId}/business-card")
public class CrmBusinessCardController {
    private static final String CRM_READ =
            "@permissionChecker.canRead(authentication, T(com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule).CRM)";
    private static final String CRM_WRITE =
            "@permissionChecker.canWrite(authentication, T(com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule).CRM)";

    private final CrmBusinessCardService service;

    public CrmBusinessCardController(CrmBusinessCardService service) { this.service = service; }

    /** Existing accounts that match the card's company / website / e-mail, and leads already using that e-mail. */
    @GetMapping("/match") @PreAuthorize(CRM_READ)
    public MatchResult match(@PathVariable Long orgId,
                             @RequestParam(required = false) String company,
                             @RequestParam(required = false) String website,
                             @RequestParam(required = false) String email) {
        return service.match(orgId, company, website, email);
    }

    /** Creates the lead, reusing a matching account or creating the account in the same transaction. */
    @PostMapping("/leads") @PreAuthorize(CRM_WRITE) @ResponseStatus(HttpStatus.CREATED)
    public SaveResult createLead(@PathVariable Long orgId, @RequestBody SaveRequest request) {
        return service.createLead(orgId, request);
    }
}
