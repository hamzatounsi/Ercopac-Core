package com.ercopac.ercopac_tracker.crm.service;

import com.ercopac.ercopac_tracker.admin.domain.ProjectCategory;
import com.ercopac.ercopac_tracker.admin.repository.ProjectCategoryRepository;
import com.ercopac.ercopac_tracker.crm.domain.*;
import com.ercopac.ercopac_tracker.crm.dto.*;
import com.ercopac.ercopac_tracker.crm.repository.*;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.security.SecurityUtils;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@Transactional
public class CrmService {
    private static final Set<String> ATTACHMENT_TYPES = Set.of(
            "application/pdf", "image/png", "image/jpeg", "text/plain",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );
    private static final List<Role> SALES_ROLES = List.of(Role.SALES_MANAGER_LEAD, Role.SALES_MANAGER);
    private static final List<Role> OPPORTUNITY_TEAM_ROLES = List.of(
            Role.SALES_MANAGER_LEAD, Role.SALES_MANAGER, Role.SYSTEM_ENGINEER);

    private final CrmPipelineStageRepository stageRepo;
    private final CrmLeadRepository leadRepo;
    private final CrmOpportunityRepository opportunityRepo;
    private final CrmActivityRepository activityRepo;
    private final CrmAccountRepository accountRepo;
    private final CrmIndustryRepository industryRepo;
    private final CrmSupplyCategoryRepository categoryRepo;
    private final ProjectCategoryRepository projectCategoryRepo;
    private final CrmOpportunityNoteRepository noteRepo;
    private final CrmOpportunityAttachmentRepository attachmentRepo;
    private final CrmOpportunityHistoryRepository historyRepo;
    private final CrmOpportunityStageHistoryRepository stageHistoryRepo;
    private final CrmSalesTargetRepository targetRepo;
    private final CrmNotificationPreferenceRepository notificationPreferenceRepo;
    private final CrmOpportunityAssignmentNotifier assignmentNotifier;
    private final OrganisationRepository organisationRepo;
    private final UserRepository userRepo;
    private final SecurityUtils security;
    private final CrmOpportunityVisibilityService opportunityVisibility;
    private final LostReasonRepository lostReasonRepo;
    private final Path attachmentRoot;

    @Autowired
    public CrmService(CrmPipelineStageRepository stageRepo,
                      CrmLeadRepository leadRepo,
                      CrmOpportunityRepository opportunityRepo,
                      CrmActivityRepository activityRepo,
                      CrmAccountRepository accountRepo,
                      CrmIndustryRepository industryRepo,
                      CrmSupplyCategoryRepository categoryRepo,
                      ProjectCategoryRepository projectCategoryRepo,
                      CrmOpportunityNoteRepository noteRepo,
                      CrmOpportunityAttachmentRepository attachmentRepo,
                      CrmOpportunityHistoryRepository historyRepo,
                      CrmOpportunityStageHistoryRepository stageHistoryRepo,
                      CrmSalesTargetRepository targetRepo,
                      CrmNotificationPreferenceRepository notificationPreferenceRepo,
                      CrmOpportunityAssignmentNotifier assignmentNotifier,
                      OrganisationRepository organisationRepo,
                      UserRepository userRepo,
                      SecurityUtils security,
                      CrmOpportunityVisibilityService opportunityVisibility,
                      LostReasonRepository lostReasonRepo,
                      @Value("${crm.storage.path:uploads/crm}") String attachmentPath) {
        this.stageRepo = stageRepo;
        this.leadRepo = leadRepo;
        this.opportunityRepo = opportunityRepo;
        this.activityRepo = activityRepo;
        this.accountRepo = accountRepo;
        this.industryRepo = industryRepo;
        this.categoryRepo = categoryRepo;
        this.projectCategoryRepo = projectCategoryRepo;
        this.noteRepo = noteRepo;
        this.attachmentRepo = attachmentRepo;
        this.historyRepo = historyRepo;
        this.stageHistoryRepo = stageHistoryRepo;
        this.targetRepo = targetRepo;
        this.notificationPreferenceRepo = notificationPreferenceRepo;
        this.assignmentNotifier = assignmentNotifier;
        this.organisationRepo = organisationRepo;
        this.userRepo = userRepo;
        this.security = security;
        this.opportunityVisibility = opportunityVisibility;
        this.lostReasonRepo = lostReasonRepo;
        this.attachmentRoot = Paths.get(attachmentPath).toAbsolutePath().normalize();
    }

    /** Compatibility seam for existing focused service tests. */
    CrmService(CrmPipelineStageRepository stageRepo,
               CrmLeadRepository leadRepo,
               CrmOpportunityRepository opportunityRepo,
               CrmActivityRepository activityRepo,
               CrmAccountRepository accountRepo,
               CrmSupplyCategoryRepository categoryRepo,
               CrmOpportunityNoteRepository noteRepo,
               CrmOpportunityAttachmentRepository attachmentRepo,
               CrmOpportunityHistoryRepository historyRepo,
               CrmOpportunityStageHistoryRepository stageHistoryRepo,
               CrmSalesTargetRepository targetRepo,
               OrganisationRepository organisationRepo,
               UserRepository userRepo,
               SecurityUtils security,
               LostReasonRepository lostReasonRepo,
               String attachmentPath) {
        this(stageRepo, leadRepo, opportunityRepo, activityRepo, accountRepo, null, categoryRepo, null,
                noteRepo, attachmentRepo, historyRepo, stageHistoryRepo, targetRepo, null, null,
                organisationRepo, userRepo, security, new CrmOpportunityVisibilityService(security),
                lostReasonRepo, attachmentPath);
    }

    // ==========================================
    // NOTIFICATION PREFERENCES
    // ==========================================
    @Transactional(readOnly = true)
    public CrmNotificationPreferenceDto getNotificationPreferences(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        AppUser user = currentUser();
        return notificationPreferenceRepo.findByOrganisation_IdAndUser_Id(organisationId, user.getId())
                .map(this::toNotificationPreferenceDto)
                .orElse(new CrmNotificationPreferenceDto(true, true, false, true));
    }

    public CrmNotificationPreferenceDto saveNotificationPreferences(Long requestedOrganisationId, CrmNotificationPreferenceDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        AppUser user = currentUser();
        CrmNotificationPreference entity = notificationPreferenceRepo
                .findByOrganisation_IdAndUser_Id(organisation.getId(), user.getId())
                .orElseGet(CrmNotificationPreference::new);
        
        entity.setOrganisation(organisation); 
        entity.setUser(user);
        entity.setEmailNotifications(dto.emailNotifications());
        entity.setStageChangeAlerts(dto.stageChangeAlerts());
        entity.setClosingDateReminders(dto.closingDateReminders());
        entity.setCommentNotifications(dto.commentNotifications()); // ✅ Saves the real value
        
        return toNotificationPreferenceDto(notificationPreferenceRepo.save(entity));
    }

    private CrmNotificationPreferenceDto toNotificationPreferenceDto(CrmNotificationPreference entity) {
        return new CrmNotificationPreferenceDto(
                entity.isEmailNotifications(), 
                entity.isStageChangeAlerts(), 
                entity.isClosingDateReminders(),
                entity.isCommentNotifications() // ✅ Reads the real value from DB
        );
    }

    // ==========================================
    // LOST REASONS
    // ==========================================
    @Transactional(readOnly = true)
    public List<LostReasonDto> getLostReasons(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        return lostReasonRepo.findByOrganisation_IdAndActiveTrueOrderByCreatedAtAsc(organisationId)
                .stream().map(this::toLostReasonDto).toList();
    }

    public LostReasonDto createLostReason(Long requestedOrganisationId, LostReasonDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        LostReason entity = new LostReason();
        entity.setOrganisation(organisation);
        entity.setName(dto.name());
        entity.setDescription(dto.description());
        entity.setActive(dto.active());
        return toLostReasonDto(lostReasonRepo.save(entity));
    }

    public LostReasonDto updateLostReason(Long requestedOrganisationId, Long id, LostReasonDto dto) {
        Long organisationId = tenant(requestedOrganisationId);
        LostReason entity = lostReasonRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Lost reason not found."));
        entity.setName(dto.name());
        entity.setDescription(dto.description());
        entity.setActive(dto.active());
        return toLostReasonDto(lostReasonRepo.save(entity));
    }

    public void deleteLostReason(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        LostReason entity = lostReasonRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Lost reason not found."));
        entity.setActive(false);
        lostReasonRepo.save(entity);
    }

    private LostReasonDto toLostReasonDto(LostReason entity) {
        return new LostReasonDto(
            entity.getId(),
            entity.getName(),
            entity.getDescription(),
            entity.isActive(),
            entity.getCreatedAt(),
            entity.getUpdatedAt()
        );
    }

    // ==========================================
    // HELPERS & SECURITY
    // ==========================================
    /** The organisation the current user may work in for this request (same rules as every CRM endpoint). */
    @Transactional(readOnly = true)
    public Long accessibleOrganisationId(Long requestedOrganisationId) {
        return tenant(requestedOrganisationId);
    }

    private Long tenant(Long requestedOrganisationId) {
        if (security.isPlatformUser()) {
            if (requestedOrganisationId == null) throw badRequest("An organisation is required.");
            return requestedOrganisationId;
        }
        Long authenticatedOrganisationId = security.getCurrentOrganisationId();
        if (requestedOrganisationId != null && !Objects.equals(requestedOrganisationId, authenticatedOrganisationId)) {
            throw forbidden("The requested organisation is not accessible.");
        }
        return authenticatedOrganisationId;
    }

    private Organisation organisation(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        return organisationRepo.findById(organisationId)
                .orElseThrow(() -> notFound("Organisation not found."));
    }

    private AppUser currentUser() {
        return userRepo.findById(security.getCurrentUserId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Current user no longer exists."));
    }

    private AppUser tenantUser(Long organisationId, Long userId) {
        if (userId == null) return null;
        return userRepo.findByIdAndOrganisation_Id(userId, organisationId)
                .orElseThrow(() -> badRequest("The selected user is outside this organisation."));
    }

    private CrmAccount account(Long organisationId, Long id) {
        return accountRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Account not found."));
    }

    private CrmLead lead(Long organisationId, Long id) {
        return leadRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Lead not found."));
    }

    private CrmOpportunity opportunity(Long organisationId, Long id) {
        CrmOpportunity opportunity = opportunityRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Opportunity not found."));
        return opportunityVisibility.requireVisible(opportunity);
    }

    private CrmPipelineStage stage(Long organisationId, Long id) {
        return stageRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Pipeline stage not found."));
    }

    private ProjectCategory category(Long organisationId, Long id) {
        return projectCategoryRepo.findByIdAndOrganisation_Id(id, organisationId)
                .filter(ProjectCategory::isActive)
                .orElseThrow(() -> badRequest("The selected organisation category is unavailable."));
    }

    // ==========================================
    // ACCOUNTS
    // ==========================================
    @Transactional(readOnly = true)
    public List<CrmAccountDto> getAccounts(Long requestedOrganisationId, String search) {
        Long organisationId = tenant(requestedOrganisationId);
        List<CrmAccount> accounts = search == null || search.isBlank()
                ? accountRepo.findByOrganisation_IdAndActiveTrueOrderByNameAsc(organisationId)
                : accountRepo.search(organisationId, search.trim());
        return accounts.stream().map(this::toAccountDto).toList();
    }

    @Transactional(readOnly = true)
    public CrmAccountDto getAccount(Long requestedOrganisationId, Long accountId) {
        return toAccountDto(account(tenant(requestedOrganisationId), accountId));
    }

    public CrmAccountDto createAccount(Long requestedOrganisationId, CrmAccountDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        requireText(dto.name(), "Account name is required.");
        if (accountRepo.findByOrganisation_IdAndNameIgnoreCase(organisation.getId(), dto.name().trim()).isPresent()) {
            throw conflict("An account with this name already exists.");
        }
        CrmAccount entity = new CrmAccount();
        entity.setOrganisation(organisation);
        mapAccount(entity, dto);
        return toAccountDto(accountRepo.save(entity));
    }

    public CrmAccountDto updateAccount(Long requestedOrganisationId, Long accountId, CrmAccountDto dto) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmAccount entity = account(organisationId, accountId);
        requireText(dto.name(), "Account name is required.");
        accountRepo.findByOrganisation_IdAndNameIgnoreCase(organisationId, dto.name().trim())
                .filter(other -> !Objects.equals(other.getId(), accountId))
                .ifPresent(other -> { throw conflict("An account with this name already exists."); });
        mapAccount(entity, dto);
        syncLegacyAccountNames(organisationId, entity);
        return toAccountDto(accountRepo.save(entity));
    }

    public void deleteAccount(Long requestedOrganisationId, Long accountId) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmAccount entity = account(organisationId, accountId);
        if (leadRepo.countByOrganisation_IdAndAccount_IdAndActiveTrue(organisationId, accountId) > 0
                || opportunityRepo.countByOrganisation_IdAndAccount_Id(organisationId, accountId) > 0) {
            throw conflict("This account still has related leads or opportunities.");
        }
        accountRepo.delete(entity);
    }

    // ==========================================
    // INDUSTRIES
    // ==========================================
    @Transactional(readOnly = true)
    public List<CrmIndustryDto> getIndustries(Long requestedOrganisationId, boolean includeInactive) {
        Long organisationId = tenant(requestedOrganisationId);
        List<CrmIndustry> industries = includeInactive
                ? industryRepo.findByOrganisation_IdOrderByNameAsc(organisationId)
                : industryRepo.findByOrganisation_IdAndActiveTrueOrderByNameAsc(organisationId);
        return industries.stream().map(this::toIndustryDto).toList();
    }

    public CrmIndustryDto createIndustry(Long requestedOrganisationId, CrmIndustryDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        String name = requiredIndustryName(dto.name());
        if (industryRepo.findByOrganisation_IdAndNameIgnoreCase(organisation.getId(), name).isPresent()) {
            throw conflict("An industry with this name already exists.");
        }
        CrmIndustry entity = new CrmIndustry();
        entity.setOrganisation(organisation); entity.setName(name); entity.setActive(dto.active());
        return toIndustryDto(industryRepo.save(entity));
    }

    public CrmIndustryDto updateIndustry(Long requestedOrganisationId, Long industryId, CrmIndustryDto dto) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmIndustry entity = industry(industryId, organisationId);
        String name = requiredIndustryName(dto.name());
        industryRepo.findByOrganisation_IdAndNameIgnoreCase(organisationId, name)
                .filter(other -> !Objects.equals(other.getId(), industryId))
                .ifPresent(other -> { throw conflict("An industry with this name already exists."); });
        entity.setName(name); entity.setActive(dto.active());
        accountRepo.findByOrganisation_IdAndIndustryReference_Id(organisationId, industryId)
                .forEach(account -> account.setIndustry(name));
        return toIndustryDto(industryRepo.save(entity));
    }

    public void deleteIndustry(Long requestedOrganisationId, Long industryId) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmIndustry entity = industry(industryId, organisationId);
        if (accountRepo.countByOrganisation_IdAndIndustryReference_Id(organisationId, industryId) > 0) {
            throw conflict("This industry is used by one or more accounts and cannot be deleted.");
        }
        industryRepo.delete(entity);
    }

    private CrmIndustry industry(Long industryId, Long organisationId) {
        return industryRepo.findByIdAndOrganisation_Id(industryId, organisationId)
                .orElseThrow(() -> notFound("Industry not found."));
    }

    private String requiredIndustryName(String value) {
        String name = blank(value);
        if (name == null) throw badRequest("Industry name is required.");
        if (name.length() > 120) throw badRequest("Industry name is too long.");
        return name;
    }

    private CrmIndustryDto toIndustryDto(CrmIndustry entity) {
        return new CrmIndustryDto(entity.getId(), entity.getName(), entity.isActive(), entity.getCreatedAt(), entity.getUpdatedAt());
    }

    private void mapAccount(CrmAccount entity, CrmAccountDto dto) {
        entity.setName(dto.name().trim());
        CrmIndustry industry = dto.industryId() == null ? null : industry(dto.industryId(), entity.getOrganisation().getId());
        entity.setIndustryReference(industry);
        entity.setIndustry(industry == null ? blank(dto.industry()) : industry.getName());
        entity.setCountry(blank(dto.country()));
        entity.setCity(blank(dto.city()));
        entity.setAddress(blank(dto.address()));
        entity.setPostalCode(blank(dto.postalCode()));
        entity.setPhone(blank(dto.phone()));
        entity.setWebsite(blank(dto.website()));
        entity.setEmployees(blank(dto.employees()));
        entity.setAnnualRevenue(nonNegative(dto.annualRevenue(), "Annual revenue"));
        entity.setCurrency(blank(dto.currency()) == null ? "EUR" : dto.currency().trim().toUpperCase(Locale.ROOT));
        entity.setOwner(tenantUser(entity.getOrganisation().getId(), dto.ownerId()));
        entity.setNotes(blank(dto.notes()));
    }

    private CrmAccountDto toAccountDto(CrmAccount entity) {
        Long organisationId = entity.getOrganisation().getId();
        long leads = leadRepo.countByOrganisation_IdAndAccount_IdAndActiveTrue(organisationId, entity.getId());
        List<CrmOpportunity> visibleOpportunities = opportunityVisibility.visible(
                opportunityRepo.findByOrganisation_IdAndAccount_IdOrderByCreatedAtDesc(organisationId, entity.getId()));
        long opportunities = visibleOpportunities.size();
        BigDecimal pipeline = visibleOpportunities.stream().map(CrmOpportunityValueCalculator::total)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CrmAccountDto(entity.getId(), entity.getName(), entity.getIndustry(),
                entity.getIndustryReference() == null ? null : entity.getIndustryReference().getId(), entity.getCountry(), entity.getCity(),
                entity.getAddress(), entity.getPhone(), entity.getWebsite(), entity.getEmployees(), entity.getAnnualRevenue(),
                entity.getCurrency(), entity.getOwner() == null ? null : entity.getOwner().getId(),
                entity.getOwner() == null ? null : entity.getOwner().getFullName(), entity.getNotes(), leads, opportunities,
                pipeline, entity.getCreatedAt(), entity.getUpdatedAt(), entity.getPostalCode());
    }

    private void syncLegacyAccountNames(Long organisationId, CrmAccount entity) {
        leadRepo.findByOrganisation_IdAndAccount_IdAndActiveTrueOrderByFullNameAsc(organisationId, entity.getId())
                .forEach(item -> item.setCompany(entity.getName()));
        opportunityRepo.findByOrganisation_IdAndAccount_IdOrderByCreatedAtDesc(organisationId, entity.getId())
                .forEach(item -> item.setAccountName(entity.getName()));
    }

    // ==========================================
    // STAGES & CATEGORIES
    // ==========================================
    public List<CrmPipelineStageDto> getStages(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        seedConfiguration(organisationId);
        return stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream().map(this::toStageDto).toList();
    }

    public CrmPipelineStageDto createStage(Long requestedOrganisationId, CrmPipelineStageDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        requireText(dto.getName(), "Stage name is required.");
        if (stageRepo.existsByOrganisation_IdAndName(organisation.getId(), dto.getName().trim())) {
            throw conflict("A stage with this name already exists.");
        }
        CrmPipelineStage entity = new CrmPipelineStage();
        entity.setOrganisation(organisation);
        mapStage(entity, dto);
        return toStageDto(stageRepo.save(entity));
    }

    public CrmPipelineStageDto updateStage(Long requestedOrganisationId, Long stageId, CrmPipelineStageDto dto) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmPipelineStage entity = stage(organisationId, stageId);
        requireText(dto.getName(), "Stage name is required.");
        mapStage(entity, dto);
        return toStageDto(stageRepo.save(entity));
    }

    public void deleteStage(Long requestedOrganisationId, Long stageId) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmPipelineStage entity = stage(organisationId, stageId);
        if (opportunityRepo.existsByOrganisation_IdAndStage_Id(organisationId, stageId)) {
            throw conflict("Move opportunities out of this stage before deleting it.");
        }
        stageRepo.delete(entity);
    }

    public List<CrmSupplyCategoryDto> getOrganisationCategories(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        migrateLegacySupplyCategories(organisationId);
        return projectCategoryRepo.findByOrganisation_IdAndActiveTrueOrderByNameAsc(organisationId)
                .stream().map(this::toCategoryDto).toList();
    }

    private void seedConfiguration(Long organisationId) {
        Organisation organisation = organisation(organisationId);
        if (stageRepo.countByOrganisation_Id(organisationId) == 0) {
            stageRepo.saveAll(List.of(
                    new CrmPipelineStage(organisation, "Make presentation", "#94a3b8", 0, 10, false, false),
                    new CrmPipelineStage(organisation, "Problem setting", "#6366f1", 1, 20, false, false),
                    new CrmPipelineStage(organisation, "Problem solving", "#06b6d4", 2, 40, false, false),
                    new CrmPipelineStage(organisation, "Proposal/Quote", "#3b82f6", 3, 65, false, false),
                    new CrmPipelineStage(organisation, "Negotiation/Revision", "#f59e0b", 4, 85, false, false),
                    new CrmPipelineStage(organisation, "Closed won", "#0f7b4f", 5, 100, true, false),
                    new CrmPipelineStage(organisation, "Closed lost", "#c0392b", 6, 0, false, true),
                    new CrmPipelineStage(organisation, "Abandoned", "#64748b", 7, 0, false, true)
            ));
        }
    }

    private void mapStage(CrmPipelineStage entity, CrmPipelineStageDto dto) {
        entity.setName(dto.getName().trim());
        entity.setColor(blank(dto.getColor()) == null ? "#64748b" : dto.getColor());
        entity.setDisplayOrder(dto.getDisplayOrder() == null ? 0 : Math.max(0, dto.getDisplayOrder()));
        entity.setProbability(probability(dto.getProbability()));
        entity.setWon(dto.isWon()); entity.setLost(dto.isLost());
    }

    private CrmPipelineStageDto toStageDto(CrmPipelineStage entity) {
        CrmPipelineStageDto dto = new CrmPipelineStageDto();
        dto.setId(entity.getId()); dto.setName(entity.getName()); dto.setColor(entity.getColor());
        dto.setDisplayOrder(entity.getDisplayOrder());
        dto.setProbability(entity.getProbability());
        dto.setWon(entity.isWon()); dto.setLost(entity.isLost());
        return dto;
    }

    private CrmSupplyCategoryDto toCategoryDto(ProjectCategory entity) {
        return new CrmSupplyCategoryDto(entity.getId(), entity.getName(), 0, entity.isActive());
    }

    private void migrateLegacySupplyCategories(Long organisationId) {
        List<CrmOpportunity> opportunities = opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId);
        for (CrmOpportunity opportunity : opportunities) {
            if (opportunity.getSupplyCategory() != null || opportunity.getLegacySupplyCategory() == null) continue;
            String name = opportunity.getLegacySupplyCategory().getName();
            ProjectCategory target = projectCategoryRepo.findByOrganisation_IdAndNameIgnoreCase(organisationId, name)
                    .orElseGet(() -> {
                        ProjectCategory created = new ProjectCategory();
                        created.setOrganisation(opportunity.getOrganisation());
                        created.setName(name);
                        created.setCode("CRM-LEGACY-" + opportunity.getLegacySupplyCategory().getId());
                        created.setDescription("Migrated from the legacy CRM supply category.");
                        created.setActive(true);
                        return projectCategoryRepo.save(created);
                    });
            opportunity.setSupplyCategory(target);
        }
    }

    // ==========================================
    // LEADS
    // ==========================================
    public List<CrmLeadDto> getLeads(Long requestedOrganisationId, String search, String status, Long accountId) {
        Long organisationId = tenant(requestedOrganisationId);
        List<CrmLead> values;
        if (accountId != null) {
            account(organisationId, accountId);
            values = leadRepo.findByOrganisation_IdAndAccount_IdAndActiveTrueOrderByFullNameAsc(organisationId, accountId);
        } else if (search != null && !search.isBlank()) {
            values = leadRepo.searchByOrgAndTerm(organisationId, search.trim());
        } else if (status != null && !status.isBlank()) {
            values = leadRepo.findByOrganisation_IdAndStatusAndActiveTrueOrderByCreatedAtDesc(
                    organisationId, parseEnum(CrmLead.Status.class, status, "lead status"));
        } else {
            values = leadRepo.findByOrganisation_IdAndActiveTrueOrderByCreatedAtDesc(organisationId);
        }
        return values.stream().map(this::toLeadDto).toList();
    }

    public CrmLeadDto getLead(Long requestedOrganisationId, Long leadId) {
        return toLeadDto(lead(tenant(requestedOrganisationId), leadId));
    }

    @Transactional(readOnly = true)
    public List<CrmActivityDto> getLeadActivities(Long requestedOrganisationId, Long leadId) {
        Long organisationId = tenant(requestedOrganisationId);
        lead(organisationId, leadId);
        return activityRepo.findByLead_IdAndOrganisation_IdOrderByCreatedAtDesc(leadId, organisationId).stream()
                .map(this::toActivityDto).toList();
    }

    public CrmActivityDto addLeadActivity(Long requestedOrganisationId, Long leadId, String description) {
        Long organisationId = tenant(requestedOrganisationId);
        requireText(description, "Activity description is required.");
        CrmLead source = lead(organisationId, leadId);
        CrmActivity item = CrmActivity.of(source.getOrganisation(), currentUser(), CrmActivity.ActivityType.NOTE_ADDED,
                description.trim());
        item.setLead(source);
        return toActivityDto(activityRepo.save(item));
    }

    public CrmLeadDto createLead(Long requestedOrganisationId, CrmLeadDto dto) {
        return createLead(requestedOrganisationId, dto, false);
    }

    /**
     * accountOptional is only used by the business card scanner, which may save a lead whose company
     * could not be read. Manual lead creation always goes through the strict variant above.
     */
    CrmLeadDto createLead(Long requestedOrganisationId, CrmLeadDto dto, boolean accountOptional) {
        Organisation organisation = organisation(requestedOrganisationId);
        CrmLead entity = new CrmLead(); entity.setOrganisation(organisation);
        mapLead(entity, dto, true, accountOptional);
        entity = leadRepo.save(entity);
        logActivity(organisation, currentUser(), CrmActivity.ActivityType.LEAD_CREATED,
                "New lead created: " + entity.getFullName(), entity, null);
        return toLeadDto(entity);
    }

    public CrmLeadDto updateLead(Long requestedOrganisationId, Long leadId, CrmLeadDto dto) {
        CrmLead entity = lead(tenant(requestedOrganisationId), leadId);
        // A lead saved from a business card without a company can be completed later; it may stay without
        // an account until one is chosen. A lead that has an account cannot lose it.
        mapLead(entity, dto, false, entity.getAccount() == null);
        return toLeadDto(leadRepo.save(entity));
    }

    public void deleteLead(Long requestedOrganisationId, Long leadId) {
        leadRepo.delete(lead(tenant(requestedOrganisationId), leadId));
    }

    public CrmOpportunityDto convertLead(Long requestedOrganisationId, Long leadId, Long stageId) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmLead source = lead(organisationId, leadId);
        if (source.getAccount() == null) throw badRequest("The lead must belong to an account before conversion.");
        if (source.isConverted()) throw conflict("This lead has already been converted.");
        source.setConverted(true); source.setConvertedAt(LocalDateTime.now()); source.setStatus(CrmLead.Status.CONVERTED);
        CrmOpportunity entity = new CrmOpportunity();
        entity.setOrganisation(source.getOrganisation());
        entity.setName(source.getAccount().getName() + " — " + source.getFullName());
        entity.setAccount(source.getAccount()); entity.setAccountName(source.getAccount().getName());
        entity.setOwner(source.getOwner()); entity.setLead(source);
        CrmPipelineStage selected = stageId == null ? firstStage(organisationId) : stage(organisationId, stageId);
        applyStage(entity, selected);
        entity = opportunityRepo.save(entity);
        recordStageHistory(entity, currentUser());
        logActivity(source.getOrganisation(), currentUser(), CrmActivity.ActivityType.LEAD_CONVERTED,
                "Lead converted to opportunity: " + entity.getName(), source, entity);
        return toOpportunityDto(entity);
    }

    private void mapLead(CrmLead entity, CrmLeadDto dto, boolean creating, boolean accountOptional) {
        requireText(dto.getFullName(), "Lead name is required.");
        if (dto.getAccountId() == null && !accountOptional) throw badRequest("An account is required for every lead.");
        CrmAccount selectedAccount = dto.getAccountId() == null ? null : account(entity.getOrganisation().getId(), dto.getAccountId());
        entity.setFullName(dto.getFullName().trim()); entity.setAccount(selectedAccount);
        entity.setCompany(selectedAccount == null ? null : selectedAccount.getName());
        entity.setJobTitle(blank(dto.getJobTitle())); entity.setEmail(blank(dto.getEmail())); entity.setPhone(blank(dto.getPhone()));
        entity.setMobile(blank(dto.getMobile())); entity.setRating(blank(dto.getRating()));
        if (dto.getSource() != null) entity.setSource(parseEnum(CrmLead.Source.class, dto.getSource(), "lead source"));
        if (dto.getStatus() != null) entity.setStatus(parseEnum(CrmLead.Status.class, dto.getStatus(), "lead status"));
        entity.setOwner(tenantUser(entity.getOrganisation().getId(), dto.getOwnerId()));
        entity.setContactedDate(dto.getContactedDate());
        entity.setNotes(blank(dto.getNotes()));
        entity.setActive(creating || dto.isActive());
    }

    private CrmLeadDto toLeadDto(CrmLead entity) {
        CrmLeadDto dto = new CrmLeadDto();
        dto.setId(entity.getId()); dto.setFullName(entity.getFullName()); dto.setCompany(entity.getCompany());
        if (entity.getAccount() != null) { dto.setAccountId(entity.getAccount().getId()); dto.setAccountName(entity.getAccount().getName()); }
        dto.setJobTitle(entity.getJobTitle()); dto.setEmail(entity.getEmail()); dto.setPhone(entity.getPhone());
        dto.setMobile(entity.getMobile()); dto.setRating(entity.getRating());
        dto.setSource(entity.getSource().name()); dto.setStatus(entity.getStatus().name());
        if (entity.getOwner() != null) { dto.setOwnerId(entity.getOwner().getId()); dto.setOwnerName(entity.getOwner().getFullName()); }
        dto.setConverted(entity.isConverted()); dto.setConvertedAt(entity.getConvertedAt());
        dto.setContactedDate(entity.getContactedDate());
        dto.setNotes(entity.getNotes());
        dto.setActive(entity.isActive()); dto.setCreatedAt(entity.getCreatedAt());
        return dto;
    }

    // ==========================================
    // OPPORTUNITIES
    // ==========================================
    public List<CrmOpportunityDto> getOpportunities(Long requestedOrganisationId, Long ownerId, Long accountId,
                                                     Long leadId, Long stageId) {
        Long organisationId = tenant(requestedOrganisationId);
        migrateLegacySupplyCategories(organisationId);
        return opportunityVisibility.visible(opportunityRepo.findFiltered(organisationId, ownerId, accountId, leadId, stageId))
                .stream().map(this::toOpportunityDto).toList();
    }

    public CrmOpportunityDto getOpportunity(Long requestedOrganisationId, Long opportunityId) {
        Long organisationId = tenant(requestedOrganisationId);
        migrateLegacySupplyCategories(organisationId);
        return toOpportunityDto(opportunity(organisationId, opportunityId));
    }

    public CrmOpportunityDto createOpportunity(Long requestedOrganisationId, CrmOpportunityDto dto) {
        Organisation organisation = organisation(requestedOrganisationId);
        seedConfiguration(organisation.getId());
        CrmOpportunity entity = new CrmOpportunity(); entity.setOrganisation(organisation);
        mapOpportunity(entity, dto, true);
        entity = opportunityRepo.save(entity);
        if (dto.getTeamMembers() != null && !dto.getTeamMembers().isEmpty()) {
            entity = replaceOpportunityTeam(entity, dto.getTeamMembers().stream().map(CrmUserDto::id).toList(), false);
        }
        recordStageHistory(entity, currentUser());
        logActivity(organisation, currentUser(), CrmActivity.ActivityType.OPPORTUNITY_CREATED,
                "New opportunity created: " + entity.getName(), null, entity);
        return toOpportunityDto(entity);
    }

    public CrmOpportunityDto updateOpportunity(Long requestedOrganisationId, Long opportunityId, CrmOpportunityDto dto) {
        CrmOpportunity entity = opportunity(tenant(requestedOrganisationId), opportunityId);
        Map<String, String> before = opportunitySnapshot(entity);
        Long oldStageId = entity.getStage() == null ? null : entity.getStage().getId();
        mapOpportunity(entity, dto, false);
        entity = opportunityRepo.save(entity);
        if (dto.getTeamMembers() != null && !dto.getTeamMembers().isEmpty()) {
            entity = replaceOpportunityTeam(entity, dto.getTeamMembers().stream().map(CrmUserDto::id).toList(), true);
        }
        List<String> changedFields = recordChanges(entity, before);
        Long newStageId = entity.getStage() == null ? null : entity.getStage().getId();
        if (!Objects.equals(oldStageId, newStageId)) {
            recordStageHistory(entity, currentUser());
            logActivity(entity.getOrganisation(), currentUser(), CrmActivity.ActivityType.STAGE_UPDATED,
                    "Stage updated to " + (entity.getStage() == null ? "Unassigned" : entity.getStage().getName()), null, entity);
        }
        if (assignmentNotifier != null && !changedFields.isEmpty()) {
            AppUser actor = currentUser();
            String message = actor.getFullName() + " updated " + entity.getName()
                    + " (" + String.join(", ", changedFields) + ")";
            assignmentNotifier.notifyOpportunityUpdated(entity, actor, "Opportunity updated", message);
        }
        return toOpportunityDto(entity);
    }

    public CrmOpportunityDto changeStage(Long requestedOrganisationId, Long opportunityId, Long stageId) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity entity = opportunity(organisationId, opportunityId);
        String old = entity.getStage() == null ? null : entity.getStage().getName();
        applyStage(entity, stage(organisationId, stageId));
        entity = opportunityRepo.save(entity);
        history(entity, "Stage", old, entity.getStage().getName());
        recordStageHistory(entity, currentUser());
        AppUser actor = currentUser();
        logActivity(entity.getOrganisation(), actor, CrmActivity.ActivityType.STAGE_UPDATED,
                "Stage updated to " + entity.getStage().getName(), null, entity);
        if (assignmentNotifier != null) {
            String message = actor.getFullName() + " changed the stage of " + entity.getName()
                    + " to " + entity.getStage().getName();
            assignmentNotifier.notifyOpportunityUpdated(entity, actor, "Opportunity stage changed", message);
        }
        return toOpportunityDto(entity);
    }

    public CrmOpportunityDto updateOpportunityTeam(Long requestedOrganisationId, Long opportunityId, List<Long> requestedUserIds) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity entity = opportunity(organisationId, opportunityId);
        return toOpportunityDto(replaceOpportunityTeam(entity, requestedUserIds, true));
    }

    private CrmOpportunity replaceOpportunityTeam(CrmOpportunity entity, List<Long> requestedUserIds, boolean recordHistory) {
        Long organisationId = entity.getOrganisation().getId();
        String before = entity.getTeamMembers().stream().map(AppUser::getFullName).sorted().collect(Collectors.joining(", "));
        Set<Long> previousMemberIds = entity.getTeamMembers().stream().map(AppUser::getId).collect(Collectors.toSet());
        
        LinkedHashSet<Long> userIds = requestedUserIds == null ? new LinkedHashSet<>() : requestedUserIds.stream()
                .filter(Objects::nonNull).collect(Collectors.toCollection(LinkedHashSet::new));
        LinkedHashSet<AppUser> members = new LinkedHashSet<>();
        for (Long userId : userIds) {
            AppUser member = tenantUser(organisationId, userId);
            if (!member.isActive() || member.getRoles().stream().noneMatch(OPPORTUNITY_TEAM_ROLES::contains)) {
                throw badRequest("Only active CRM users can be assigned to an opportunity team.");
            }
            members.add(member);
        }
        entity.getTeamMembers().clear();
        entity.getTeamMembers().addAll(members);
        entity = opportunityRepo.save(entity);
        String after = entity.getTeamMembers().stream().map(AppUser::getFullName).sorted().collect(Collectors.joining(", "));
        if (recordHistory && !Objects.equals(before, after)) history(entity, "Team", blank(before), blank(after));
        
        if (assignmentNotifier != null) {
            assignmentNotifier.notifyNewAssignments(entity, previousMemberIds);
        }
        return entity;
    }

    public CrmOpportunityDto markWon(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmPipelineStage won = stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream()
                .filter(CrmPipelineStage::isWon).findFirst().orElseThrow(() -> conflict("No won stage is configured."));
        return changeStage(organisationId, id, won.getId());
    }

    public CrmOpportunityDto markLost(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmPipelineStage lost = stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream()
                .filter(CrmPipelineStage::isLost).findFirst().orElseThrow(() -> conflict("No lost stage is configured."));
        return changeStage(organisationId, id, lost.getId());
    }

    public void deleteOpportunity(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity entity = opportunity(organisationId, id);

        activityRepo.deleteAllByOpportunity_IdAndOrganisation_Id(id, organisationId);
        noteRepo.deleteAllByOpportunity_IdAndOrganisation_Id(id, organisationId);
        historyRepo.deleteAllByOpportunity_IdAndOrganisation_Id(id, organisationId);
        stageHistoryRepo.deleteAllByOpportunity_IdAndOrganisation_Id(id, organisationId);

        attachmentRepo.findByOpportunity_IdAndOrganisation_IdOrderByUploadedAtDesc(id, organisationId)
                .forEach(attachment -> {
                    Path tenantRoot = attachmentRoot.resolve(String.valueOf(organisationId)).normalize();
                    Path target = tenantRoot.resolve(attachment.getStoragePath()).normalize();
                    if (target.startsWith(tenantRoot)) {
                        try { Files.deleteIfExists(target); } catch (IOException ignored) { }
                    }
                });
        attachmentRepo.deleteAllByOpportunity_IdAndOrganisation_Id(id, organisationId);
        opportunityRepo.delete(entity);
    }

    public void archiveOpportunity(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity entity = opportunityRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Opportunity not found."));
        entity.setArchived(true);
        entity.setArchivedAt(LocalDateTime.now());
        opportunityRepo.save(entity);
    }

    @Transactional(readOnly = true)
    public List<CrmOpportunityDto> getArchivedOpportunities(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        return opportunityRepo.findByOrganisation_IdAndArchivedTrueOrderByArchivedAtDesc(organisationId)
                .stream().map(this::toOpportunityDto).toList();
    }

    public void restoreOpportunity(Long requestedOrganisationId, Long id) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity entity = opportunityRepo.findByIdAndOrganisation_Id(id, organisationId)
                .orElseThrow(() -> notFound("Opportunity not found."));
        entity.setArchived(false);
        entity.setArchivedAt(null);
        opportunityRepo.save(entity);
    }

    private void mapOpportunity(CrmOpportunity entity, CrmOpportunityDto dto, boolean creating) {
        Long organisationId = entity.getOrganisation().getId();
        requireText(dto.getName(), "Opportunity name is required.");
        if (dto.getAccountId() == null) throw badRequest("An account is required for every opportunity.");
        CrmAccount selectedAccount = account(organisationId, dto.getAccountId());
        entity.setName(dto.getName().trim()); entity.setAccount(selectedAccount); entity.setAccountName(selectedAccount.getName());
        if (opportunityVisibility.isRestrictedRole()) {
            AppUser actor = currentUser();
            Long existingOwnerId = entity.getOwner() == null ? null : entity.getOwner().getId();
            if (creating) {
                if (dto.getOwnerId() != null && !Objects.equals(dto.getOwnerId(), actor.getId())) {
                    throw forbidden("You cannot assign this opportunity to another user.");
                }
                entity.setOwner(actor);
            } else if (dto.getOwnerId() != null && !Objects.equals(dto.getOwnerId(), existingOwnerId)) {
                throw forbidden("You cannot change the opportunity owner.");
            }
        } else {
            entity.setOwner(tenantUser(organisationId, dto.getOwnerId()));
        }
        if (dto.getLeadId() == null) entity.setLead(null);
        else {
            CrmLead contact = lead(organisationId, dto.getLeadId());
            if (contact.getAccount() == null || !Objects.equals(contact.getAccount().getId(), selectedAccount.getId())) {
                throw badRequest("The contact person must belong to the selected account.");
            }
            entity.setLead(contact);
        }
        entity.setSupplyCategory(dto.getSupplyCategoryId() == null ? null : category(organisationId, dto.getSupplyCategoryId()));
        entity.setOpportunityType(blank(dto.getOpportunityType())); entity.setPipeline(blank(dto.getPipeline()));
        entity.setQuoteNumber(blank(dto.getQuoteNumber())); entity.setQuoteRequestedDate(dto.getQuoteRequestedDate());
        entity.setQuoteSubmittedDate(dto.getQuoteSubmittedDate()); entity.setShipmentDate(dto.getShipmentDate());
        entity.setClosingDate(dto.getClosingDate()); entity.setNextStep(blank(dto.getNextStep()));
        entity.setDescription(blank(dto.getDescription()) != null ? blank(dto.getDescription()) : blank(dto.getNotes()));
        entity.setCurrency(blank(dto.getCurrency()) == null ? "EUR" : dto.getCurrency().trim().toUpperCase(Locale.ROOT));
        entity.setMaterialValue(nonNegative(dto.getMaterialValue(), "Material value"));
        entity.setServicesValue(nonNegative(dto.getServicesValue(), "Services value"));
        entity.setErcopacMaterialValue(nonNegative(dto.getErcopacMaterialValue(), "Ercopac material value"));
        entity.setThirdPartyMaterialValue(nonNegative(dto.getThirdPartyMaterialValue(), "Third-party material value"));
        entity.setErcopacResaleValue(nonNegative(dto.getErcopacResaleValue(), "Ercopac resale value"));
        entity.setResaleValue(nonNegative(dto.getResaleValue(), "Resale value"));
        entity.setDiscount(discount(dto.getDiscount()));
        entity.setValue(CrmOpportunityValueCalculator.total(entity));
        validateSplit(entity.getErcopacMaterialValue(), entity.getThirdPartyMaterialValue(), entity.getValue(), "Sales split");
        validateSplit(entity.getErcopacResaleValue(), entity.getResaleValue(), entity.getValue(), "Resale split");
        CrmPipelineStage selectedStage = dto.getStageId() == null
                ? (creating ? firstStage(organisationId) : entity.getStage()) : stage(organisationId, dto.getStageId());
        if (selectedStage != null) applyStage(entity, selectedStage);
        entity.setProbability(probability(dto.getProbability()));
    }

    private void applyStage(CrmOpportunity entity, CrmPipelineStage selected) {
        entity.setStage(selected);
        entity.setProbability(selected.getProbability());
        entity.setWon(selected.isWon()); entity.setLost(selected.isLost());
    }

    private CrmPipelineStage firstStage(Long organisationId) {
        return stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream().findFirst()
                .orElseThrow(() -> conflict("No pipeline stage is configured."));
    }

    private CrmOpportunityDto toOpportunityDto(CrmOpportunity entity) {
        CrmOpportunityDto dto = new CrmOpportunityDto();
        dto.setId(entity.getId()); dto.setName(entity.getName()); dto.setAccountName(entity.getAccountName());
        if (entity.getAccount() != null) { dto.setAccountId(entity.getAccount().getId()); dto.setAccountCountry(entity.getAccount().getCountry()); }
        if (entity.getStage() != null) { dto.setStageId(entity.getStage().getId()); dto.setStageName(entity.getStage().getName()); dto.setStageColor(entity.getStage().getColor()); }
        dto.setValue(CrmOpportunityValueCalculator.total(entity)); dto.setCurrency(entity.getCurrency()); dto.setProbability(entity.getProbability());
        dto.setDiscount(zero(entity.getDiscount()));
        dto.setDiscountedValue(CrmOpportunityValueCalculator.discounted(entity));
        dto.setExpectedRevenue(CrmOpportunityValueCalculator.expectedRevenue(entity));
        dto.setClosingDate(entity.getClosingDate()); dto.setWon(entity.isWon()); dto.setLost(entity.isLost());
        if (entity.getOwner() != null) { dto.setOwnerId(entity.getOwner().getId()); dto.setOwnerName(entity.getOwner().getFullName()); }
        if (entity.getLead() != null) { dto.setLeadId(entity.getLead().getId()); dto.setContactName(entity.getLead().getFullName()); }
        if (entity.getSupplyCategory() != null) { dto.setSupplyCategoryId(entity.getSupplyCategory().getId()); dto.setSupplyCategoryName(entity.getSupplyCategory().getName()); }
        else if (entity.getLegacySupplyCategory() != null) { dto.setSupplyCategoryName(entity.getLegacySupplyCategory().getName()); }
        dto.setOpportunityType(entity.getOpportunityType()); dto.setPipeline(entity.getPipeline()); dto.setQuoteNumber(entity.getQuoteNumber());
        dto.setQuoteRequestedDate(entity.getQuoteRequestedDate()); dto.setQuoteSubmittedDate(entity.getQuoteSubmittedDate());
        dto.setShipmentDate(entity.getShipmentDate()); dto.setNextStep(entity.getNextStep()); dto.setDescription(entity.getDescription());
        dto.setNotes(entity.getDescription()); dto.setMaterialValue(entity.getMaterialValue()); dto.setServicesValue(entity.getServicesValue());
        dto.setErcopacMaterialValue(entity.getErcopacMaterialValue()); dto.setThirdPartyMaterialValue(entity.getThirdPartyMaterialValue());
        dto.setErcopacResaleValue(entity.getErcopacResaleValue()); dto.setResaleValue(entity.getResaleValue());
        dto.setCreatedAt(entity.getCreatedAt());
        dto.setTeamMembers(entity.getTeamMembers().stream()
                .sorted(Comparator.comparing(AppUser::getFullName, String.CASE_INSENSITIVE_ORDER))
                .map(this::toCrmUserDto).toList());
        return dto;
    }

    // ==========================================
    // NOTES, ATTACHMENTS & AUDIT
    // ==========================================
    public List<CrmOpportunityNoteDto> getNotes(Long requestedOrganisationId, Long opportunityId) {
        Long organisationId = tenant(requestedOrganisationId); opportunity(organisationId, opportunityId);
        return noteRepo.findByOpportunity_IdAndOrganisation_IdOrderByCreatedAtAsc(opportunityId, organisationId)
                .stream().map(this::toNoteDto).toList();
    }

    public CrmOpportunityNoteDto addNote(Long requestedOrganisationId, Long opportunityId, String content) {
        Long organisationId = tenant(requestedOrganisationId);
        requireText(content, "Note content is required.");
        CrmOpportunity opportunity = opportunity(organisationId, opportunityId);
        AppUser actor = currentUser();
        CrmOpportunityNote note = new CrmOpportunityNote(); note.setOrganisation(opportunity.getOrganisation());
        note.setOpportunity(opportunity); note.setAuthor(actor); note.setContent(content.trim());
        note = noteRepo.save(note);
        logActivity(opportunity.getOrganisation(), actor, CrmActivity.ActivityType.NOTE_ADDED,
                "Note added to " + opportunity.getName(), null, opportunity);
        if (assignmentNotifier != null) {
            String message = actor.getFullName() + " added a note to " + opportunity.getName() + ": " + content.trim();
            assignmentNotifier.notifyOpportunityUpdated(opportunity, actor, "New note on opportunity", message);
        }
        return toNoteDto(note);
    }

    public CrmOpportunityNoteDto updateNote(Long requestedOrganisationId, Long opportunityId, Long noteId, String content) {
        Long organisationId = tenant(requestedOrganisationId); requireText(content, "Note content is required.");
        opportunity(organisationId, opportunityId);
        CrmOpportunityNote note = noteRepo.findByIdAndOpportunity_IdAndOrganisation_Id(noteId, opportunityId, organisationId)
                .orElseThrow(() -> notFound("Note not found."));
        note.setContent(content.trim()); return toNoteDto(noteRepo.save(note));
    }

    public void deleteNote(Long requestedOrganisationId, Long opportunityId, Long noteId) {
        Long organisationId = tenant(requestedOrganisationId);
        opportunity(organisationId, opportunityId);
        noteRepo.delete(noteRepo.findByIdAndOpportunity_IdAndOrganisation_Id(noteId, opportunityId, organisationId)
                .orElseThrow(() -> notFound("Note not found.")));
    }

    public List<CrmOpportunityAttachmentDto> getAttachments(Long requestedOrganisationId, Long opportunityId) {
        Long organisationId = tenant(requestedOrganisationId); opportunity(organisationId, opportunityId);
        return attachmentRepo.findByOpportunity_IdAndOrganisation_IdOrderByUploadedAtDesc(opportunityId, organisationId)
                .stream().map(this::toAttachmentDto).toList();
    }

    public CrmOpportunityAttachmentDto uploadAttachment(Long requestedOrganisationId, Long opportunityId, MultipartFile file) {
        Long organisationId = tenant(requestedOrganisationId);
        CrmOpportunity opportunity = opportunity(organisationId, opportunityId);
        if (file == null || file.isEmpty()) throw badRequest("A non-empty attachment is required.");
        if (file.getSize() > 10 * 1024 * 1024) throw badRequest("Attachment must not exceed 10 MB.");
        String type = Optional.ofNullable(file.getContentType()).orElse("application/octet-stream");
        if (!ATTACHMENT_TYPES.contains(type)) throw badRequest("Unsupported attachment type.");
        String original = sanitizeFileName(file.getOriginalFilename());
        String stored = UUID.randomUUID() + extension(type);
        Path tenantRoot = attachmentRoot.resolve(String.valueOf(organisationId)).normalize();
        Path target = tenantRoot.resolve(stored).normalize();
        if (!target.startsWith(tenantRoot)) throw badRequest("Invalid attachment path.");
        try { Files.createDirectories(tenantRoot); Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException exception) { throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store attachment."); }
        AppUser actor = currentUser();
        CrmOpportunityAttachment attachment = new CrmOpportunityAttachment();
        attachment.setOrganisation(opportunity.getOrganisation()); attachment.setOpportunity(opportunity);
        attachment.setOriginalFileName(original); attachment.setStoredFileName(stored); attachment.setStoragePath(stored);
        attachment.setContentType(type); attachment.setFileSize(file.getSize()); attachment.setUploadedBy(actor);
        attachment = attachmentRepo.save(attachment);
        logActivity(opportunity.getOrganisation(), actor, CrmActivity.ActivityType.OFFER_ATTACHED,
                "File attached: " + original, null, opportunity);
        if (assignmentNotifier != null) {
            String message = actor.getFullName() + " attached a file to " + opportunity.getName() + ": " + original;
            assignmentNotifier.notifyOpportunityUpdated(opportunity, actor, "New attachment on opportunity", message);
        }
        return toAttachmentDto(attachment);
    }

    @Transactional(readOnly = true)
    public AttachmentDownload downloadAttachment(Long requestedOrganisationId, Long opportunityId, Long attachmentId) {
        Long organisationId = tenant(requestedOrganisationId);
        opportunity(organisationId, opportunityId);
        CrmOpportunityAttachment attachment = attachmentRepo
                .findByIdAndOpportunity_IdAndOrganisation_Id(attachmentId, opportunityId, organisationId)
                .orElseThrow(() -> notFound("Attachment not found."));
        Path tenantRoot = attachmentRoot.resolve(String.valueOf(organisationId)).normalize();
        Path path = tenantRoot.resolve(attachment.getStoragePath()).normalize();
        if (!path.startsWith(tenantRoot) || !Files.isRegularFile(path)) throw notFound("Attachment file not found.");
        return new AttachmentDownload(new FileSystemResource(path), attachment.getOriginalFileName(), attachment.getContentType());
    }

    public void deleteAttachment(Long requestedOrganisationId, Long opportunityId, Long attachmentId) {
        Long organisationId = tenant(requestedOrganisationId);
        opportunity(organisationId, opportunityId);
        CrmOpportunityAttachment attachment = attachmentRepo
                .findByIdAndOpportunity_IdAndOrganisation_Id(attachmentId, opportunityId, organisationId)
                .orElseThrow(() -> notFound("Attachment not found."));
        Path tenantRoot = attachmentRoot.resolve(String.valueOf(organisationId)).normalize();
        Path target = tenantRoot.resolve(attachment.getStoragePath()).normalize();
        if (!target.startsWith(tenantRoot)) throw badRequest("Invalid attachment path.");
        try { Files.deleteIfExists(target); } catch (IOException ignored) { }
        attachmentRepo.delete(attachment);
    }

    public List<CrmOpportunityHistoryDto> getHistory(Long requestedOrganisationId, Long opportunityId) {
        Long organisationId = tenant(requestedOrganisationId); opportunity(organisationId, opportunityId);
        return historyRepo.findByOpportunity_IdAndOrganisation_IdOrderByCreatedAtDesc(opportunityId, organisationId)
                .stream().map(item -> new CrmOpportunityHistoryDto(item.getId(), item.getFieldName(), item.getOldValue(), item.getNewValue(),
                        item.getChangedBy() == null ? null : item.getChangedBy().getId(),
                        item.getChangedBy() == null ? null : item.getChangedBy().getFullName(), item.getCreatedAt())).toList();
    }

    public List<CrmOpportunityStageHistoryDto> getStageHistory(Long requestedOrganisationId, Long opportunityId) {
        Long organisationId = tenant(requestedOrganisationId); opportunity(organisationId, opportunityId);
        return stageHistoryRepo.findByOpportunity_IdAndOrganisation_IdOrderByEnteredAtDesc(opportunityId, organisationId)
                .stream().map(item -> new CrmOpportunityStageHistoryDto(item.getId(), item.getStage() == null ? null : item.getStage().getId(),
                        item.getStageName(), item.getProbability(), item.getClosingDate(),
                        item.getModifiedBy() == null ? null : item.getModifiedBy().getId(),
                        item.getModifiedBy() == null ? null : item.getModifiedBy().getFullName(), item.getEnteredAt())).toList();
    }

    private List<String> recordChanges(CrmOpportunity entity, Map<String, String> before) {
        Map<String, String> after = opportunitySnapshot(entity);
        List<String> changedFields = new ArrayList<>();
        before.forEach((field, oldValue) -> {
            String newValue = after.get(field);
            if (!Objects.equals(oldValue, newValue)) {
                history(entity, field, oldValue, newValue);
                changedFields.add(field);
            }
        });
        return changedFields;
    }

    private Map<String, String> opportunitySnapshot(CrmOpportunity entity) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("Opportunity name", entity.getName()); result.put("Account", entity.getAccountName());
        result.put("Contact person", entity.getLead() == null ? null : entity.getLead().getFullName());
        result.put("Stage", entity.getStage() == null ? null : entity.getStage().getName());
        result.put("Value", string(entity.getValue())); result.put("Probability", string(entity.getProbability()));
        result.put("Discount", string(entity.getDiscount()));
        result.put("Expected revenue", string(CrmOpportunityValueCalculator.expectedRevenue(entity)));
        result.put("Owner", entity.getOwner() == null ? null : entity.getOwner().getFullName());
        result.put("Closing date", string(entity.getClosingDate())); result.put("Supply category", entity.getSupplyCategory() == null ? null : entity.getSupplyCategory().getName());
        result.put("Description", entity.getDescription()); result.put("Next step", entity.getNextStep());
        return result;
    }

    private void history(CrmOpportunity opportunity, String field, String oldValue, String newValue) {
        CrmOpportunityHistory item = new CrmOpportunityHistory(); item.setOrganisation(opportunity.getOrganisation());
        item.setOpportunity(opportunity); item.setFieldName(field); item.setOldValue(oldValue); item.setNewValue(newValue);
        item.setChangedBy(currentUser()); historyRepo.save(item);
    }

    private void recordStageHistory(CrmOpportunity opportunity, AppUser user) {
        if (opportunity.getStage() == null) return;
        CrmOpportunityStageHistory item = new CrmOpportunityStageHistory();
        item.setOrganisation(opportunity.getOrganisation()); item.setOpportunity(opportunity); item.setStage(opportunity.getStage());
        item.setStageName(opportunity.getStage().getName()); item.setProbability(opportunity.getProbability());
        item.setClosingDate(opportunity.getClosingDate()); item.setModifiedBy(user); stageHistoryRepo.save(item);
    }

    // ==========================================
    // DASHBOARD, REPORTS & ANALYTICS
    // ==========================================
    public CrmDashboardDto getDashboard(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId); seedConfiguration(organisationId);
        AppUser me = currentUser();
        boolean isLead = me.hasRole(Role.SALES_MANAGER_LEAD);

        List<CrmOpportunity> visible = opportunityVisibility.visible(
                opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId));
        Set<Long> visibleIds = visible.stream().map(CrmOpportunity::getId).collect(Collectors.toSet());
        CrmDashboardDto dto = new CrmDashboardDto();
        dto.setOpenOpportunities(visible.stream().filter(item -> !item.isWon() && !item.isLost()).count());
        dto.setPipelineValue(visible.stream().filter(item -> !item.isWon() && !item.isLost())
                .map(CrmOpportunityValueCalculator::total).reduce(BigDecimal.ZERO, BigDecimal::add));

        LocalDate now = LocalDate.now();
        LocalDate currentMonthStart = now.withDayOfMonth(1);
        LocalDate currentMonthEnd = now.withDayOfMonth(now.lengthOfMonth());
        LocalDate lastMonthStart = currentMonthStart.minusMonths(1);
        LocalDate lastMonthEnd = lastMonthStart.withDayOfMonth(lastMonthStart.lengthOfMonth());

        if (isLead) {
            dto.setActiveLeads(leadRepo.countByOrganisation_IdAndContactedDateBetween(
                    organisationId, currentMonthStart, currentMonthEnd));
            dto.setContactedLeadsLastMonth(leadRepo.countByOrganisation_IdAndContactedDateBetween(
                    organisationId, lastMonthStart, lastMonthEnd));
        } else {
            dto.setActiveLeads(leadRepo.countByOrganisation_IdAndOwner_IdAndContactedDateBetween(
                    organisationId, me.getId(), currentMonthStart, currentMonthEnd));
            dto.setContactedLeadsLastMonth(leadRepo.countByOrganisation_IdAndOwner_IdAndContactedDateBetween(
                    organisationId, me.getId(), lastMonthStart, lastMonthEnd));
        }

        LocalDateTime monthStart = now.withDayOfMonth(1).atStartOfDay();
        dto.setWonThisMonth(visible.stream().filter(item -> item.isWon() && !item.getUpdatedAt().isBefore(monthStart)).count());

        LocalDate weekEnd = now.plusDays(7);
        dto.setClosingThisWeekCount(visible.stream()
                .filter(item -> !item.isWon() && !item.isLost())
                .filter(item -> item.getClosingDate() != null
                        && !item.getClosingDate().isBefore(now)
                        && !item.getClosingDate().isAfter(weekEnd))
                .count());

        int currentYear = now.getYear();
        LocalDateTime yearStart = LocalDate.of(currentYear, 1, 1).atStartOfDay();
        BigDecimal wonThisYear = visible.stream()
                .filter(item -> item.isWon() && !item.getUpdatedAt().isBefore(yearStart))
                .filter(item -> isLead || (item.getOwner() != null && Objects.equals(item.getOwner().getId(), me.getId())))
                .map(item -> zero(item.getValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        dto.setWonThisYear(wonThisYear);

        BigDecimal target;
        if (isLead) {
            target = targetRepo.sumAmountByOrganisation_IdAndTargetYear(organisationId, currentYear);
        } else {
            target = targetRepo.findByOrganisation_IdAndUser_IdAndTargetYear(organisationId, me.getId(), currentYear)
                    .map(CrmSalesTarget::getAmount)
                    .orElse(BigDecimal.ZERO);
        }
        dto.setAnnualTarget(target);

        dto.setRecentActivities(activityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId, PageRequest.of(0, 10))
                .stream().filter(item -> item.getOpportunity() == null || visibleIds.contains(item.getOpportunity().getId()))
                .map(this::toActivityDto).toList());

        dto.setClosingThisMonth(visible.stream()
                .filter(item -> isLead || (item.getOwner() != null && Objects.equals(item.getOwner().getId(), me.getId())))
                .filter(item -> item.getClosingDate() != null
                        && !item.getClosingDate().isBefore(currentMonthStart)
                        && !item.getClosingDate().isAfter(currentMonthEnd))
                .sorted(Comparator.comparing(CrmOpportunity::getClosingDate)).map(this::toOpportunityDto).toList());

        Map<String, Long> sources = new LinkedHashMap<>();
        leadRepo.countBySource(organisationId).forEach(row -> sources.put(row[0].toString(), (Long) row[1])); dto.setLeadsBySource(sources);
        Map<Long, Long> counts = new HashMap<>();
        visible.stream().filter(item -> item.getStage() != null)
                .forEach(item -> counts.merge(item.getStage().getId(), 1L, Long::sum));
        List<CrmPipelineStageDto> stages = stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream().map(value -> {
            CrmPipelineStageDto stageDto = toStageDto(value); stageDto.setOpportunityCount(counts.getOrDefault(value.getId(), 0L).intValue()); return stageDto;
        }).toList(); dto.setPipeline(stages);
        return dto;
    }

    public CrmReportsDto getReports(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        migrateLegacySupplyCategories(organisationId);
        List<CrmOpportunity> values = opportunityVisibility.visible(
                opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId));
        BigDecimal total = values.stream().map(CrmOpportunityValueCalculator::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal weighted = values.stream().map(CrmOpportunityValueCalculator::expectedRevenue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new CrmReportsDto(values.size(), total, weighted,
                breakdown(values, item -> item.getAccount() == null ? "Unspecified" : defaultValue(item.getAccount().getCountry(), "Unspecified")),
                breakdown(values, item -> item.getStage() == null ? "Unassigned" : item.getStage().getName()),
                breakdown(values, item -> item.getSupplyCategory() == null ?
                        (item.getLegacySupplyCategory() == null ? "Unspecified" : item.getLegacySupplyCategory().getName()) : item.getSupplyCategory().getName()),
                values.stream().map(item -> zero(item.getMaterialValue())).reduce(BigDecimal.ZERO, BigDecimal::add),
                values.stream().map(item -> zero(item.getServicesValue())).reduce(BigDecimal.ZERO, BigDecimal::add),
                values.stream().map(this::toOpportunityDto).toList());
    }

    @Transactional(readOnly = true)
    public CrmAnalyticsDto getAnalytics(Long requestedOrganisationId, String requestedOpportunityType) {
        Long organisationId = tenant(requestedOrganisationId);
        String opportunityType = blank(requestedOpportunityType);
        List<CrmOpportunity> opportunities = opportunityVisibility.visible(opportunityType == null
                ? opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId)
                : opportunityRepo.findByOrganisation_IdAndOpportunityTypeIgnoreCaseOrderByCreatedAtDesc(organisationId, opportunityType));
        BigDecimal pipelineValue = opportunities.stream().filter(item -> !item.isWon() && !item.isLost())
                .map(item -> zero(item.getValue())).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal wonValue = opportunities.stream().filter(CrmOpportunity::isWon)
                .map(item -> zero(item.getValue())).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<Long, List<CrmOpportunity>> byStage = opportunities.stream()
                .filter(item -> item.getStage() != null)
                .collect(Collectors.groupingBy(item -> item.getStage().getId()));
        List<CrmAnalyticsDto.StageMetric> stages = stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream()
                .map(stage -> {
                    List<CrmOpportunity> stageOpportunities = byStage.getOrDefault(stage.getId(), List.of());
                    BigDecimal value = stageOpportunities.stream().map(item -> zero(item.getValue()))
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new CrmAnalyticsDto.StageMetric(stage.getName(), stage.getColor(), stageOpportunities.size(), value);
                }).toList();
        List<CrmAnalyticsDto.SourceMetric> sources = leadRepo.countBySource(organisationId).stream()
                .map(row -> new CrmAnalyticsDto.SourceMetric(
                        defaultValue(row[0] == null ? null : row[0].toString(), "Unspecified"),
                        ((Number) row[1]).longValue()))
                .toList();
        return new CrmAnalyticsDto(opportunityType, opportunities.size(), pipelineValue, wonValue,
                leadRepo.countByOrganisation_IdAndActiveTrue(organisationId), stages, sources,
                opportunities.stream().map(this::toOpportunityDto).toList());
    }

    private List<CrmReportsDto.Breakdown> breakdown(List<CrmOpportunity> values, Function<CrmOpportunity, String> classifier) {
        return values.stream().collect(Collectors.groupingBy(classifier, LinkedHashMap::new, Collectors.toList())).entrySet().stream()
                .map(entry -> new CrmReportsDto.Breakdown(entry.getKey(), entry.getValue().size(),
                        entry.getValue().stream().map(item -> zero(item.getValue())).reduce(BigDecimal.ZERO, BigDecimal::add)))
                .sorted(Comparator.comparingLong(CrmReportsDto.Breakdown::count).reversed()).toList();
    }

    // ==========================================
    // USERS & MANAGER VIEW
    // ==========================================
    public List<CrmUserDto> getCrmUsers(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        return userRepo.findByOrganisation_IdAndRoleInAndActiveTrueOrderByFullNameAsc(organisationId, OPPORTUNITY_TEAM_ROLES)
                .stream().map(this::toCrmUserDto).toList();
    }

    public List<CrmUserDto> getOpportunityTeamUsers(Long requestedOrganisationId) {
        Long organisationId = tenant(requestedOrganisationId);
        return userRepo.findByOrganisation_IdAndRoleInAndActiveTrueOrderByFullNameAsc(organisationId, OPPORTUNITY_TEAM_ROLES)
                .stream().map(this::toCrmUserDto).toList();
    }

    private CrmUserDto toCrmUserDto(AppUser user) {
        return new CrmUserDto(user.getId(), user.getFullName(), user.getEmail(), crmRoleName(user));
    }

    public CrmManagerViewDto getManagerView(Long requestedOrganisationId, int year) {
        Long organisationId = tenant(requestedOrganisationId);
        List<AppUser> team = userRepo.findByOrganisation_IdAndRoleInAndActiveTrueOrderByFullNameAsc(organisationId, SALES_ROLES);
        List<CrmOpportunity> opportunities = opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId);
        Map<Long, CrmSalesTarget> targets = targetRepo.findByOrganisation_IdAndTargetYear(organisationId, year).stream()
                .collect(Collectors.toMap(item -> item.getUser().getId(), Function.identity()));
        List<CrmManagerViewDto.TeamMember> members = team.stream().map(user -> {
            List<CrmOpportunity> owned = opportunities.stream().filter(item -> item.getOwner() != null && Objects.equals(item.getOwner().getId(), user.getId())).toList();
            CrmSalesTarget target = targets.get(user.getId());
            return new CrmManagerViewDto.TeamMember(user.getId(), user.getFullName(), crmRoleName(user), owned.size(),
                    owned.stream().filter(item -> !item.isLost()).map(item -> zero(item.getValue())).reduce(BigDecimal.ZERO, BigDecimal::add),
                    owned.stream().filter(CrmOpportunity::isWon).map(item -> zero(item.getValue())).reduce(BigDecimal.ZERO, BigDecimal::add),
                    target == null ? BigDecimal.ZERO : target.getAmount(), target == null ? "EUR" : target.getCurrency());
        }).toList();
        return new CrmManagerViewDto(members, opportunities.stream().map(this::toOpportunityDto).toList(), year);
    }

    public CrmManagerViewDto.TeamMember saveTarget(Long requestedOrganisationId, Long userId, int year, BigDecimal amount, String currency) {
        Organisation organisation = organisation(requestedOrganisationId);
        AppUser user = tenantUser(organisation.getId(), userId);
        if (user == null || user.getRoles().stream().noneMatch(SALES_ROLES::contains)) throw badRequest("Targets can only be assigned to CRM sales users.");
        CrmSalesTarget target = targetRepo.findByOrganisation_IdAndUser_IdAndTargetYear(organisation.getId(), userId, year)
                .orElseGet(CrmSalesTarget::new);
        target.setOrganisation(organisation); target.setUser(user); target.setTargetYear(year);
        target.setAmount(nonNegative(amount, "Target")); target.setCurrency(blank(currency) == null ? "EUR" : currency.toUpperCase(Locale.ROOT));
        targetRepo.save(target);
        return getManagerView(organisation.getId(), year).team().stream().filter(item -> Objects.equals(item.userId(), userId)).findFirst().orElseThrow();
    }

    private String crmRoleName(AppUser user) {
        return user.getRoles().stream().filter(SALES_ROLES::contains).sorted()
                .map(Enum::name).findFirst()
                .orElseGet(() -> user.getPrimaryRole() == null ? "" : user.getPrimaryRole().name());
    }

    // ==========================================
    // HELPERS & UTILS
    // ==========================================
    private void logActivity(Organisation organisation, AppUser user, CrmActivity.ActivityType type, String description,
                             CrmLead lead, CrmOpportunity opportunity) {
        CrmActivity item = CrmActivity.of(organisation, user, type, description); item.setLead(lead); item.setOpportunity(opportunity); activityRepo.save(item);
    }

    private CrmActivityDto toActivityDto(CrmActivity item) {
        CrmActivityDto dto = new CrmActivityDto(); dto.setId(item.getId()); dto.setActivityType(item.getActivityType().name());
        dto.setDescription(item.getDescription()); dto.setCreatedAt(item.getCreatedAt()); dto.setMetadata(item.getMetadata());
        if (item.getUser() != null) { dto.setUserId(item.getUser().getId()); dto.setUserName(item.getUser().getFullName()); }
        if (item.getLead() != null) dto.setLeadId(item.getLead().getId());
        if (item.getOpportunity() != null) dto.setOpportunityId(item.getOpportunity().getId());
        return dto;
    }

    private CrmOpportunityNoteDto toNoteDto(CrmOpportunityNote note) {
        return new CrmOpportunityNoteDto(note.getId(), note.getAuthor().getId(), note.getAuthor().getFullName(), note.getContent(), note.getCreatedAt(), note.getUpdatedAt());
    }

    private CrmOpportunityAttachmentDto toAttachmentDto(CrmOpportunityAttachment attachment) {
        return new CrmOpportunityAttachmentDto(attachment.getId(), attachment.getOriginalFileName(), attachment.getContentType(),
                attachment.getFileSize(), attachment.getUploadedBy().getId(), attachment.getUploadedBy().getFullName(), attachment.getUploadedAt());
    }

    public record AttachmentDownload(Resource resource, String fileName, String contentType) {}

    private String extension(String contentType) {
        return switch (contentType) {
            case "application/pdf" -> ".pdf"; case "image/png" -> ".png"; case "image/jpeg" -> ".jpg";
            case "text/plain" -> ".txt"; case "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> ".docx";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> ".xlsx";
            default -> throw badRequest("Unsupported attachment type.");
        };
    }

    private String sanitizeFileName(String value) {
        String name = Optional.ofNullable(value).orElse("attachment").replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1); return name.replaceAll("[^a-zA-Z0-9._ -]", "_");
    }

    private <E extends Enum<E>> E parseEnum(Class<E> type, String value, String label) {
        try { return Enum.valueOf(type, value.trim().toUpperCase(Locale.ROOT)); }
        catch (Exception exception) { throw badRequest("Invalid " + label + "."); }
    }

    private int clamp(int value) { return Math.max(0, Math.min(100, value)); }

    private int probability(Integer value) {
        int probability = value == null ? 0 : value;
        if (probability < 0 || probability > 100) throw badRequest("Probability must be between 0 and 100.");
        return probability;
    }

    private BigDecimal discount(BigDecimal value) {
        BigDecimal discount = value == null ? BigDecimal.ZERO : value;
        if (discount.signum() < 0 || discount.compareTo(BigDecimal.valueOf(100)) > 0) {
            throw badRequest("Discount must be between 0 and 100.");
        }
        return discount.setScale(2, RoundingMode.HALF_UP);
    }

    private void validateSplit(BigDecimal left, BigDecimal right, BigDecimal total, String label) {
        if (!CrmOpportunityValueCalculator.splitMatches(left, right, total)) {
            throw badRequest(label + " must equal Total Value.");
        }
    }

    @Transactional(readOnly = true)
    public SalesDashboardDto getSalesDashboard(Long requestedOrganisationId, String opportunityType) {
        Long organisationId = tenant(requestedOrganisationId);
        AppUser currentUser = currentUser();
        boolean isManagerOrLead = currentUser.hasRole(Role.SALES_MANAGER_LEAD) || currentUser.hasRole(Role.MANAGER);

        List<CrmOpportunity> allOpps;
        if (isManagerOrLead) {
            allOpps = opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId);
        } else {
            allOpps = opportunityVisibility.visible(opportunityRepo.findByOrganisation_IdOrderByCreatedAtDesc(organisationId));
        }

        if (opportunityType != null && !opportunityType.isBlank()) {
            final String typeFilter = opportunityType.trim().toUpperCase();
            allOpps = allOpps.stream()
                    .filter(opp -> typeFilter.equals(opp.getOpportunityType()))
                    .collect(Collectors.toList());
        }
        
        SalesDashboardDto dto = new SalesDashboardDto();
        java.time.LocalDate now = java.time.LocalDate.now();
        java.time.LocalDateTime monthStartDt = now.withDayOfMonth(1).atStartOfDay();

        dto.setOrderIntakeMtd(allOpps.stream()
                .filter(o -> o.isWon() && !o.getUpdatedAt().isBefore(monthStartDt))
                .map(o -> zero(o.getValue())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));

        dto.setPipelineValue(allOpps.stream()
                .filter(o -> !o.isWon() && !o.isLost())
                .map(o -> zero(o.getValue())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add));

        dto.setOpenOpportunities(allOpps.stream().filter(o -> !o.isWon() && !o.isLost()).count());

        Long wonCount = allOpps.stream().filter(CrmOpportunity::isWon).count();
        Long lostCount = allOpps.stream().filter(CrmOpportunity::isLost).count();
        double totalClosed = wonCount + lostCount;
        dto.setWinRate(totalClosed > 0 ? (wonCount * 100.0 / totalClosed) : 0.0);

        java.util.Map<Long, List<CrmOpportunity>> byStage = allOpps.stream()
                .filter(o -> !o.isWon() && !o.isLost() && o.getStage() != null)
                .collect(java.util.stream.Collectors.groupingBy(o -> o.getStage().getId()));
        
        dto.setPipelineByStage(stageRepo.findByOrganisation_IdOrderByDisplayOrderAsc(organisationId).stream()
                .map(stage -> {
                    List<CrmOpportunity> stageOpps = byStage.getOrDefault(stage.getId(), java.util.List.of());
                    java.math.BigDecimal val = stageOpps.stream().map(o -> zero(o.getValue())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
                    return new SalesDashboardDto.StageMetricDto(stage.getName(), stage.getColor(), (long) stageOpps.size(), val);
                }).collect(java.util.stream.Collectors.toList()));

        dto.setTopOpportunities(allOpps.stream()
                .filter(o -> !o.isWon() && !o.isLost())
                .sorted(java.util.Comparator.comparing((CrmOpportunity o) -> zero(o.getValue())).reversed())
                .limit(5)
                .map(this::toOpportunityDto)
                .collect(java.util.stream.Collectors.toList()));

        java.math.BigDecimal annualTarget = targetRepo.sumAmountByOrganisation_IdAndTargetYear(organisationId, now.getYear());
        if (annualTarget == null) annualTarget = java.math.BigDecimal.ZERO;
        java.math.BigDecimal monthlyTarget = annualTarget.divide(java.math.BigDecimal.valueOf(12), 2, java.math.RoundingMode.HALF_UP);

        java.util.List<SalesDashboardDto.MonthlyRevenueDto> monthly = new java.util.ArrayList<>();
        for (int i = 5; i >= 0; i--) {
            java.time.LocalDate mStart = now.minusMonths(i).withDayOfMonth(1);
            java.time.LocalDate mEnd = mStart.withDayOfMonth(mStart.lengthOfMonth());
            java.time.LocalDateTime mStartDt = mStart.atStartOfDay();
            java.time.LocalDateTime mEndDt = mEnd.atTime(23, 59, 59);
            
            java.math.BigDecimal actual = allOpps.stream()
                    .filter(o -> o.isWon() && !o.getUpdatedAt().isBefore(mStartDt) && !o.getUpdatedAt().isAfter(mEndDt))
                    .map(o -> zero(o.getValue())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
            
            String monthLabel = mStart.format(java.time.format.DateTimeFormatter.ofPattern("MMM yyyy"));
            monthly.add(new SalesDashboardDto.MonthlyRevenueDto(monthLabel, monthlyTarget, actual));
        }
        dto.setMonthlyRevenue(monthly);

        return dto;
    }

    private BigDecimal sum(BigDecimal left, BigDecimal right) { return zero(left).add(zero(right)); }
    private BigDecimal zero(BigDecimal value) { return value == null ? BigDecimal.ZERO : value; }
    private BigDecimal nonNegative(BigDecimal value, String label) {
        if (value != null && value.signum() < 0) throw badRequest(label + " cannot be negative."); return value;
    }
    private String blank(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    private String defaultValue(String value, String fallback) { return value == null || value.isBlank() ? fallback : value; }
    private String string(Object value) { return value == null ? null : value.toString(); }
    private void requireText(String value, String message) { if (value == null || value.isBlank()) throw badRequest(message); }
    private ResponseStatusException badRequest(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private ResponseStatusException forbidden(String message) { return new ResponseStatusException(HttpStatus.FORBIDDEN, message); }
    private ResponseStatusException notFound(String message) { return new ResponseStatusException(HttpStatus.NOT_FOUND, message); }
    private ResponseStatusException conflict(String message) { return new ResponseStatusException(HttpStatus.CONFLICT, message); }
}