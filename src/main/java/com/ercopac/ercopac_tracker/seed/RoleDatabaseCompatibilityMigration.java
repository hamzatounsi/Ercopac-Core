package com.ercopac.ercopac_tracker.seed;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * This project uses Hibernate schema update rather than Flyway.  Hibernate
 * does not revise an existing PostgreSQL CHECK constraint when a Java enum
 * grows, so role compatibility is handled explicitly and idempotently here.
 *
 * Role columns are compared as text ({@code cast(... as varchar)}): PostgreSQL
 * stores them as varchar (the cast changes nothing there), while Hibernate 6
 * creates them as a native ENUM on H2 (tests), where comparing with a value
 * outside the Java enum, such as the database-only PMO role, is an error.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RoleDatabaseCompatibilityMigration implements CommandLineRunner {

    private final JdbcTemplate jdbcTemplate;

    public RoleDatabaseCompatibilityMigration(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    @Transactional
    public void run(String... args) {
        // Add the two newly billable organisation role limits without
        // resetting existing organisations or subscriptions.
        jdbcTemplate.execute("alter table public.organisations add column if not exists sales_manager_licence_limit integer not null default 0");
        jdbcTemplate.execute("alter table public.organisations add column if not exists client_licence_limit integer not null default 0");
        jdbcTemplate.execute("alter table public.role_permissions drop constraint if exists role_permissions_role_check");
        jdbcTemplate.execute("alter table public.admin_licence_assignments drop constraint if exists admin_licence_assignments_licence_type_check");

        if (columnExists("users", "role")) {
            jdbcTemplate.execute("alter table public.users drop constraint if exists users_role_check");
            jdbcTemplate.update("""
                    update public.users
                    set role = case upper(trim(role))
                        when 'OWNER' then 'PLATFORM_OWNER'
                        when 'ADMIN' then case when organisation_id is null then 'PLATFORM_OWNER' else 'ORG_ADMIN' end
                        when 'ORGANIZATION_ADMIN' then 'ORG_ADMIN'
                        when 'ORGANISATION_ADMIN' then 'ORG_ADMIN'
                        when 'GENERAL_MANAGER' then 'PROJECT_MANAGER'
                        when 'PLATFORM_ADMIN' then case when organisation_id is null then 'PLATFORM_OWNER' else 'ORG_ADMIN' end
                        else upper(trim(role))
                    end
                    where role is not null
                    """);
            Integer unsupportedLegacyRoles = jdbcTemplate.queryForObject("""
                    select count(*) from public.users
                    where role is not null and cast(role as varchar) not in (
                        'PLATFORM_OWNER', 'ORG_ADMIN', 'PROJECT_MANAGER', 'PROJECT_MANAGER_LEAD', 'MANAGER',
                        'DEPARTMENT_MANAGER', 'EMPLOYEE', 'SALES_MANAGER_LEAD', 'SALES_MANAGER', 'SYSTEM_ENGINEER', 'CLIENT',
                        'H24', 'H24_LEAD', 'PMO'
                    )
                    """, Integer.class);
            if (unsupportedLegacyRoles != null && unsupportedLegacyRoles > 0) {
                throw new IllegalStateException("Unsupported legacy role values remain in users");
            }
            jdbcTemplate.update("""
                    insert into public.user_roles (user_id, role)
                    select u.id, u.role from public.users u
                    where u.role is not null and not exists (
                        select 1 from public.user_roles ur where ur.user_id = u.id and ur.role = u.role
                    )
                    """);
            jdbcTemplate.execute("alter table public.users drop column role");
        }

        // Normalize casing + remap any legacy PMO variations in one pass.
        jdbcTemplate.update("""
                update public.user_roles
                set role = case upper(trim(role))
                    when 'PMO' then 'PMO'
                    else upper(trim(role))
                end
                where role is not null
                """);

        // The legacy allocation enum predated the business roles. Keep old
        // allocations readable while moving them to the final role values.
        jdbcTemplate.update("""
                update public.admin_licence_assignments
                set licence_type = case upper(trim(licence_type))
                    when 'ADMIN' then 'ORG_ADMIN'
                    when 'PM' then 'PROJECT_MANAGER'
                    when 'MANAGER' then 'PROJECT_MANAGER'
                    when 'DEPT_MANAGER' then 'DEPARTMENT_MANAGER'
                    when 'READ_ONLY' then 'EMPLOYEE'
                    else upper(trim(licence_type))
                end
                where licence_type is not null
                """);

        // Non-resource roles must not remain in department capacity/resource
        // planning because of historical seed or admin-profile defaults.
        jdbcTemplate.update("""
                update public.users u
                set department_id = null,
                    department_code = null,
                    resource_type_id = null,
                    internal_user = false
                where not exists (
                    select 1 from public.user_roles ur
                    where ur.user_id = u.id and ur.role in (
                        'PROJECT_MANAGER', 'PROJECT_MANAGER_LEAD', 'DEPARTMENT_MANAGER', 'EMPLOYEE'
                    )
                )
                """);

        // Role permissions use the same enum values and must be migrated
        // before permission checks read them.
        jdbcTemplate.update("""
                update public.role_permissions
                set role = case upper(trim(role))
                    when 'GENERAL_MANAGER' then 'PROJECT_MANAGER'
                    when 'PLATFORM_ADMIN' then 'ORG_ADMIN'
                    else upper(trim(role))
                end
                where role is not null
                """);

        Integer unsupportedRoles = jdbcTemplate.queryForObject("""
                select count(*) from public.user_roles
                where role is not null
                  and cast(role as varchar) not in (
                    'PLATFORM_OWNER', 'ORG_ADMIN', 'PROJECT_MANAGER', 'PROJECT_MANAGER_LEAD', 'MANAGER',
                    'DEPARTMENT_MANAGER', 'EMPLOYEE',
                    'SALES_MANAGER_LEAD', 'SALES_MANAGER', 'SYSTEM_ENGINEER', 'CLIENT',
                    'H24', 'H24_LEAD', 'PMO'
                  )
                """, Integer.class);
        if (unsupportedRoles != null && unsupportedRoles > 0) {
            throw new IllegalStateException("Unsupported role values remain in user_roles; migration was not applied");
        }

        jdbcTemplate.execute("alter table public.user_roles drop constraint if exists user_roles_role_check");
        jdbcTemplate.execute("""
                alter table public.user_roles add constraint user_roles_role_check check (
                    cast(role as varchar) in (
                        'PLATFORM_OWNER', 'ORG_ADMIN', 'PROJECT_MANAGER', 'PROJECT_MANAGER_LEAD', 'MANAGER',
                        'DEPARTMENT_MANAGER', 'EMPLOYEE',
                        'SALES_MANAGER_LEAD', 'SALES_MANAGER', 'SYSTEM_ENGINEER', 'CLIENT',
                        'H24', 'H24_LEAD', 'PMO'
                    )
                )
                """);

        jdbcTemplate.execute("""
                alter table public.role_permissions add constraint role_permissions_role_check check (
                    cast(role as varchar) in (
                        'PLATFORM_OWNER', 'ORG_ADMIN', 'PROJECT_MANAGER', 'PROJECT_MANAGER_LEAD', 'MANAGER',
                        'DEPARTMENT_MANAGER', 'EMPLOYEE',
                        'SALES_MANAGER_LEAD', 'SALES_MANAGER', 'SYSTEM_ENGINEER', 'CLIENT',
                        'H24', 'H24_LEAD', 'PMO'
                    )
                )
                """);

        jdbcTemplate.execute("""
                alter table public.admin_licence_assignments
                add constraint admin_licence_assignments_licence_type_check check (
                    cast(licence_type as varchar) in (
                        'ORG_ADMIN', 'PROJECT_MANAGER', 'DEPARTMENT_MANAGER',
                        'EMPLOYEE', 'SALES_MANAGER_LEAD', 'SALES_MANAGER', 'SYSTEM_ENGINEER', 'CLIENT',
                        'PMO'
                    )
                )
                """);
    }

    private boolean columnExists(String table, String column) {
        Integer count = jdbcTemplate.queryForObject("""
                select count(*) from information_schema.columns
                where lower(table_schema) = 'public'
                  and lower(table_name) = lower(?)
                  and lower(column_name) = lower(?)
                """, Integer.class, table, column);
        return count != null && count > 0;
    }
}