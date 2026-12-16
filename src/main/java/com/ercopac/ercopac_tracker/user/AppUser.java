package com.ercopac.ercopac_tracker.user;

import com.ercopac.ercopac_tracker.admin.domain.Customer;
import com.ercopac.ercopac_tracker.department.domain.Department;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.projectum.actions.domain.ActionAssignee;
import com.ercopac.ercopac_tracker.projectum.actions.domain.ActionItem;
import com.ercopac.ercopac_tracker.projectum.change_requests.domain.ChangeRequest;
import com.ercopac.ercopac_tracker.projectum.risks.domain.RiskItem;
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.domain.TaskResourceAssignment;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.ercopac.ercopac_tracker.common.NameNormalizer;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "users")
public class AppUser {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 150)
    private String fullName;

    @Column(nullable = false, unique = true, length = 180)
    private String email;

    @Column(nullable = false)
    private String passwordHash;

    /**
     * Session generation: every JWT carries the value it was issued with, and a token whose value
     * differs from this column no longer authenticates. Only {@code UserRepository.incrementAuthVersion}
     * changes it (an atomic SQL update), so a stale entity save can never move it back.
     */
    @Column(name = "auth_version", nullable = false, insertable = false, updatable = false,
            columnDefinition = "bigint default 0")
    private long authVersion;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_roles", joinColumns = @JoinColumn(name = "user_id"))
    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 40)
    private Set<Role> roles = new LinkedHashSet<>();

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id")
    private Organisation organisation;

    @Column(name = "employee_code", length = 40)
    private String employeeCode;

    // ── PROPER FK to Department ─────────────────────────────────
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "department_id")
    private Department department1;

    // ── KEPT for backward compat ────────────────────────────────
    @Column(name = "department_code", length = 30)
    private String departmentCode;

    @Column(name = "job_title", length = 80)
    private String jobTitle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "resource_type_id")
    private ResourceType resourceType;

    @Column(name = "seniority", length = 30)
    private String seniority;

    @Column(name = "hours_per_day")
    private Integer hoursPerDay = 8;

    @Column(name = "days_per_week")
    private Integer daysPerWeek = 5;

    @Column(name = "workdays", length = 30)
    private String workdays = "MON-FRI";

    @Column(name = "color", length = 20)
    private String color;

    @Column(name = "internal_user", nullable = false)
    private boolean internalUser = true;

    @Column(name = "default_rate", precision = 12, scale = 2)
    private BigDecimal defaultRate;

    @Column(name = "rate_type", length = 20)
    private String rateType;

    @Column(name = "currency", length = 10)
    private String currency;

    @Column(name = "notes", length = 1000)
    private String notes;

    @Column(nullable = false)
    private boolean active = true;

    private Boolean emailNotificationsEnabled = true;

    // UI preferences; null until the user chooses (the API then returns the defaults "en" / "light")
    @Column(name = "preferred_language", length = 5)
    private String preferredLanguage;

    @Column(name = "preferred_theme", length = 10)
    private String preferredTheme;

    // INTERNAL staff or CUSTOMER account (Ticketing only). The column default fills existing rows (UserTypeMigration).
    @Enumerated(EnumType.STRING)
    @Column(name = "user_type", nullable = false, length = 20, columnDefinition = "varchar(20) default 'INTERNAL'")
    private UserType userType = UserType.INTERNAL;

    // Customer a CUSTOMER account belongs to; always null for INTERNAL accounts
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    public AppUser() {}

    public AppUser(String fullName, String email, String passwordHash, Role role) {
        this.fullName = NameNormalizer.upper(fullName);
        this.email = email;
        this.passwordHash = passwordHash;
        setRoles(Set.of(role));
        this.active = true;
        this.internalUser = true;
        this.hoursPerDay = 8;
        this.daysPerWeek = 5;
        this.workdays = "MON-FRI";
    }

    public Long getId() { return id; }
    @PrePersist
    @PreUpdate
    void normalizeFullName() {
        fullName = NameNormalizer.upper(fullName);
    }

    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = NameNormalizer.upper(fullName); }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public long getAuthVersion() { return authVersion; }
    public Set<Role> getRoles() { return roles; }
    public void setRoles(Collection<Role> roles) {
        this.roles.clear();
        if (roles != null) this.roles.addAll(roles);
    }
    public boolean hasRole(Role role) { return role != null && roles.contains(role); }
    public boolean hasAnyRole(Collection<Role> candidates) {
        return candidates != null && candidates.stream().anyMatch(roles::contains);
    }
    public boolean hasAnyRole(Role... candidates) {
        return candidates != null && hasAnyRole(List.of(candidates));
    }
    public boolean requiresResourceProfile() {
        return roles.stream().anyMatch(Role::requiresResourceProfile);
    }
    /** For legacy display-only DTOs; authorization must always inspect the full role set. */
    public Role getPrimaryRole() {
        return roles.stream().sorted().findFirst().orElse(null);
    }
    public Organisation getOrganisation() { return organisation; }
    public void setOrganisation(Organisation organisation) { this.organisation = organisation; }
    public String getEmployeeCode() { return employeeCode; }
    public void setEmployeeCode(String employeeCode) { this.employeeCode = employeeCode; }

    // Department FK — keeps departmentCode string in sync
    public Department getDepartment() { return department1; }
    public void setDepartment(Department department) {
        this.department1 = department;
        this.departmentCode = department != null ? department.getCode() : null;
    }

    // departmentCode string — derived from FK
    public String getDepartmentCode() {
        if (department1 != null) return department1.getCode();
        return departmentCode;
    }
    public void setDepartmentCode(String departmentCode) { this.departmentCode = departmentCode; }

    public String getJobTitle() { return jobTitle; }
    public void setJobTitle(String jobTitle) { this.jobTitle = jobTitle; }
    public ResourceType getResourceType() { return resourceType; }
    public void setResourceType(ResourceType resourceType) { this.resourceType = resourceType; }
    public String getSeniority() { return seniority; }
    public void setSeniority(String seniority) { this.seniority = seniority; }
    public Integer getHoursPerDay() { return hoursPerDay; }
    public void setHoursPerDay(Integer hoursPerDay) { this.hoursPerDay = hoursPerDay; }
    public Integer getDaysPerWeek() { return daysPerWeek; }
    public void setDaysPerWeek(Integer daysPerWeek) { this.daysPerWeek = daysPerWeek; }
    public String getWorkdays() { return workdays; }
    public void setWorkdays(String workdays) { this.workdays = workdays; }
    public String getColor() { return color; }
    public void setColor(String color) { this.color = color; }
    public boolean isInternalUser() { return internalUser; }
    public void setInternalUser(boolean internalUser) { this.internalUser = internalUser; }
    public BigDecimal getDefaultRate() { return defaultRate; }
    public void setDefaultRate(BigDecimal defaultRate) { this.defaultRate = defaultRate; }
    public String getRateType() { return rateType; }
    public void setRateType(String rateType) { this.rateType = rateType; }
    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }
    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Boolean getEmailNotificationsEnabled() { return emailNotificationsEnabled; }
    public void setEmailNotificationsEnabled(Boolean v) { this.emailNotificationsEnabled = v; }
    public String getUsername() { return email; }
    public String getPreferredLanguage() { return preferredLanguage; }
    public void setPreferredLanguage(String preferredLanguage) { this.preferredLanguage = preferredLanguage; }
    public String getPreferredTheme() { return preferredTheme; }
    public void setPreferredTheme(String preferredTheme) { this.preferredTheme = preferredTheme; }
    public UserType getUserType() { return userType == null ? UserType.INTERNAL : userType; }
    public void setUserType(UserType userType) { this.userType = userType == null ? UserType.INTERNAL : userType; }
    public boolean isCustomerUser() { return getUserType() == UserType.CUSTOMER; }
    public Customer getCustomer() { return customer; }
    public void setCustomer(Customer customer) { this.customer = customer; }
}
