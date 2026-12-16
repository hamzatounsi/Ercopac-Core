package com.ercopac.ercopac_tracker.user;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.ercopac.ercopac_tracker.projectum.risks.dto.RiskItemDto;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<AppUser, Long> {

    Optional<AppUser> findByEmail(String email);

    Optional<AppUser> findByEmailIgnoreCase(String email);

    boolean existsByEmail(String email);

    boolean existsByEmailIgnoreCase(String email);

    long countByOrganisation_Id(Long organisationId);

    long countByOrganisation_IdAndActiveTrue(Long organisationId);

    @Query("select count(distinct u) from AppUser u join u.roles r where u.organisation.id = :organisationId and r = :role")
    long countByOrganisation_IdAndRole(@Param("organisationId") Long organisationId, @Param("role") Role role);

    @Query("select count(distinct u) from AppUser u join u.roles r where r = :role")
    long countByRole(@Param("role") Role role);

    Optional<AppUser> findByIdAndOrganisation_Id(Long id, Long organisationId);

    boolean existsByOrganisation_IdAndEmployeeCode(Long organisationId, String employeeCode);

    boolean existsByOrganisation_IdAndEmployeeCodeIgnoreCase(Long organisationId, String employeeCode);

    Optional<AppUser> findByOrganisation_IdAndEmployeeCode(Long organisationId, String employeeCode);

    Optional<AppUser> findByOrganisation_IdAndEmployeeCodeIgnoreCase(Long organisationId, String employeeCode);

    @Query("select distinct u from AppUser u join u.roles r where u.organisation.id = :organisationId and r = :role order by u.fullName")
    List<AppUser> findByOrganisation_IdAndRoleOrderByFullNameAsc(@Param("organisationId") Long organisationId, @Param("role") Role role);

    @Query("select distinct u from AppUser u join u.roles r where u.organisation.id = :organisationId and r in :roles and u.active = true order by u.fullName")
    List<AppUser> findByOrganisation_IdAndRoleInAndActiveTrueOrderByFullNameAsc(@Param("organisationId") Long organisationId, @Param("roles") Collection<Role> roles);

    List<AppUser> findByOrganisation_IdAndDepartmentCodeOrderByFullNameAsc(Long organisationId, String departmentCode);

    List<AppUser> findByOrganisation_IdOrderByFullNameAsc(Long organisationId);

    Optional<AppUser> findByOrganisation_IdAndFullNameIgnoreCase(Long organisationId, String fullName);

    // FIXED: was using String resourceType, now uses resourceType.code
    @Query("SELECT u FROM AppUser u WHERE u.organisation.id = :organisationId AND LOWER(u.resourceType.code) = LOWER(:resourceTypeCode) AND u.active = true ORDER BY u.fullName ASC")
    List<AppUser> findByOrganisationIdAndResourceTypeCodeAndActiveTrue(
            @Param("organisationId") Long organisationId,
            @Param("resourceTypeCode") String resourceTypeCode);

    // All active users in org (no filter):
    List<AppUser> findByOrganisation_IdAndActiveTrueOrderByFullNameAsc(Long organisationId);

    @Query("select count(distinct u) from AppUser u join u.roles r where u.organisation.id = :organisationId and r = :role and u.active = true")
    int countByOrganisation_IdAndRoleAndActiveTrue(@Param("organisationId") Long organisationId, @Param("role") Role role);

    @Query("select count(distinct u) from AppUser u join u.roles r where u.organisation.id = :organisationId and r in :roles and u.active = true")
    long countByOrganisation_IdAndRoleInAndActiveTrue(@Param("organisationId") Long organisationId, @Param("roles") Collection<Role> roles);

    long countByOrganisation_IdAndDepartment1_Id(Long organisationId, Long departmentId);

    long countByOrganisation_IdAndDepartmentCode(Long organisationId, String departmentCode);

    @Query("""
        select count(u)
        from AppUser u
        where u.organisation.id = :organisationId
          and (
                u.department1.id = :departmentId or
                (u.department1 is null and u.departmentCode = :departmentCode)
              )
    """)
    long countOrganisationUsersInDepartment(
            @Param("organisationId") Long organisationId,
            @Param("departmentId") Long departmentId,
            @Param("departmentCode") String departmentCode
    );

    @Query("""
        select count(u)
        from AppUser u
        where u.organisation.id = :organisationId
          and u.active = true
          and u.department1 is null
          and (u.departmentCode is null or trim(u.departmentCode) = '')
    """)
    long countActiveUsersWithoutDepartment(@Param("organisationId") Long organisationId);

    @Query("""
        select distinct u
        from AppUser u
        left join u.department1 d
        left join u.customer cu
        where u.organisation.id = :organisationId
          and (
                :searchPattern is null or
                lower(coalesce(u.fullName, '')) like :searchPattern or
                lower(coalesce(u.email, '')) like :searchPattern or
                lower(coalesce(u.employeeCode, '')) like :searchPattern
              )
          and (:departmentId is null or d.id = :departmentId)
          and (:role is null or :role member of u.roles)
          and (:active is null or u.active = :active)
          and u.userType = :userType
          and (:customerId is null or cu.id = :customerId)
    """)
    Page<AppUser> searchOrganisationUsers(
            @Param("organisationId") Long organisationId,
            @Param("searchPattern") String searchPattern,
            @Param("departmentId") Long departmentId,
            @Param("role") Role role,
            @Param("active") Boolean active,
            @Param("userType") UserType userType,
            @Param("customerId") Long customerId,
            Pageable pageable
    );

    @Query("""
        select distinct u
        from AppUser u
        where (:organisationId is null or u.organisation.id = :organisationId)
          and (
                :searchPattern is null or
                lower(coalesce(u.fullName, '')) like :searchPattern or
                lower(coalesce(u.email, '')) like :searchPattern or
                lower(coalesce(u.employeeCode, '')) like :searchPattern or
                lower(coalesce(u.departmentCode, '')) like :searchPattern or
                lower(coalesce(u.jobTitle, '')) like :searchPattern or
                lower(coalesce(u.resourceType.code, '')) like :searchPattern
              )
          and (:departmentCode is null or u.departmentCode = :departmentCode)
          and (:role is null or :role member of u.roles)
          and (:active is null or u.active = :active)
          and (:internalUser is null or u.internalUser = :internalUser)
          and (
                :scoped = false or
                upper(u.resourceType.code) in :scopeResourceTypes or
                upper(coalesce(u.departmentCode, '')) = upper(:scopeDepartmentCode)
              )
        order by u.fullName asc
    """)
    Page<AppUser> searchResources(
            @Param("organisationId") Long organisationId,
            @Param("searchPattern") String searchPattern,
            @Param("departmentCode") String departmentCode,
            @Param("role") Role role,
            @Param("active") Boolean active,
            @Param("internalUser") Boolean internalUser,
            @Param("scoped") boolean scoped,
            @Param("scopeResourceTypes") java.util.Collection<String> scopeResourceTypes,
            @Param("scopeDepartmentCode") String scopeDepartmentCode,
            Pageable pageable
    );

    @Query("""
        select u
        from AppUser u
        where u.organisation.id = :organisationId
          and u.active = true
          and (:departmentCode is null or u.departmentCode = :departmentCode)
        order by u.fullName asc
    """)
    List<AppUser> findActiveResourcesByOrganisationId(
            @Param("organisationId") Long organisationId,
            @Param("departmentCode") String departmentCode
    );

    @Query("""
        select distinct u.departmentCode
        from AppUser u
        where u.organisation.id = :organisationId
          and u.departmentCode is not null
          and trim(u.departmentCode) <> ''
        order by u.departmentCode asc
    """)
    List<String> findDistinctDepartmentCodesByOrganisationId(@Param("organisationId") Long organisationId);

    // FIXED: now queries resourceType.code instead of resourceType string
    @Query("""
        select distinct u.resourceType.code
        from AppUser u
        where u.organisation.id = :organisationId
          and u.resourceType is not null
        order by u.resourceType.code asc
    """)
    List<String> findDistinctResourceTypesByOrganisationId(@Param("organisationId") Long organisationId);

    @Query("""
        select distinct u.seniority
        from AppUser u
        where u.organisation.id = :organisationId
          and u.seniority is not null
          and trim(u.seniority) <> ''
        order by u.seniority asc
    """)
    List<String> findDistinctSenioritiesByOrganisationId(@Param("organisationId") Long organisationId);

    @Query("SELECT u FROM AppUser u LEFT JOIN FETCH u.organisation WHERE u.email = :email")
    Optional<AppUser> findByEmail1(@Param("email") String email);

    /** For checks made outside a persistence context (WebSocket): the organisation is loaded too. */
    @Query("SELECT u FROM AppUser u LEFT JOIN FETCH u.organisation WHERE u.id = :id")
    Optional<AppUser> findWithOrganisationById(@Param("id") Long id);

    /**
     * Ends every session of the user: JWTs carrying the previous value stop authenticating.
     * A single SQL update, so it locks the row and concurrent increments are never lost; pending
     * entity changes (the new password hash) are flushed first so both commit together.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = "update users set auth_version = auth_version + 1 where id = :userId", nativeQuery = true)
    int incrementAuthVersion(@Param("userId") Long userId);

    /** The committed value, read from the database rather than from a possibly stale entity. */
    @Query(value = "select auth_version from users where id = :userId", nativeQuery = true)
    Optional<Long> findAuthVersionById(@Param("userId") Long userId);

    @Query("select u from AppUser u join u.roles r where u.organisation.id = :organisationId and r = :role order by u.id")
    List<AppUser> findByOrganisationIdAndRole(@Param("organisationId") Long organisationId, @Param("role") Role role);
    default Optional<AppUser> findFirstByOrganisationIdAndRole(Long organisationId, Role role) {
        return findByOrganisationIdAndRole(organisationId, role).stream().findFirst();
    }
    // Active users holding one of the roles or the resource type (e.g. the H24 team: H24 / H24_LEAD role or H24 resource type)
    @Query("""
        select distinct u
        from AppUser u
        left join u.roles r
        left join u.resourceType rt
        where u.organisation.id = :organisationId
          and u.active = true
          and (r in :roles or upper(rt.code) = upper(:resourceTypeCode))
        order by u.fullName asc
    """)
    List<AppUser> findActiveByRolesOrResourceTypeCode(
            @Param("organisationId") Long organisationId,
            @Param("roles") Collection<Role> roles,
            @Param("resourceTypeCode") String resourceTypeCode);

    List<AppUser> findByOrganisation_IdAndResourceType_IdAndActiveTrue(
    	    Long organisationId, Long resourceTypeId);
 // Add this inside UserRepository.java
    List<AppUser> findByOrganisation_IdAndDepartment1_IdOrderByFullNameAsc(Long organisationId, Long departmentId);
    
}
