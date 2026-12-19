package com.ercopac.ercopac_tracker.config;

import com.ercopac.ercopac_tracker.security.JwtAuthFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfigurationSource;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.DispatcherType;
import java.io.IOException;
import java.time.Instant;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthFilter jwtAuthFilter;
    private final CorsConfigurationSource corsConfigurationSource;

    private static final String[] PLATFORM_ROLES = {
            "PLATFORM_OWNER", "ROLE_PLATFORM_OWNER"
    };

    private static final String[] ORG_ADMIN_ROLES = {
            "PLATFORM_OWNER", "ROLE_PLATFORM_OWNER",
            "ORG_ADMIN", "ROLE_ORG_ADMIN"
    };

    private static final String[] ORG_ADMIN_ONLY = { "ORG_ADMIN", "ROLE_ORG_ADMIN" };

    private static final String[] MANAGER_ROLES = {
            "PLATFORM_OWNER", "ROLE_PLATFORM_OWNER",
            "PROJECT_MANAGER", "ROLE_PROJECT_MANAGER",
            "PROJECT_MANAGER_LEAD", "ROLE_PROJECT_MANAGER_LEAD",
            "DEPARTMENT_MANAGER", "ROLE_DEPARTMENT_MANAGER","PMO", "ROLE_PMO"
    };

    private static final String[] EMPLOYEE_ROLES = { "EMPLOYEE", "ROLE_EMPLOYEE" };

    /** Roles that pick a customer in a form (projects, tickets, CRM). Not CLIENT, EMPLOYEE or PLATFORM_OWNER. */
    private static final String[] CUSTOMER_PICKER_ROLES = {
            "ORG_ADMIN", "ROLE_ORG_ADMIN",
            "PROJECT_MANAGER", "ROLE_PROJECT_MANAGER",
            "PROJECT_MANAGER_LEAD", "ROLE_PROJECT_MANAGER_LEAD",
            "DEPARTMENT_MANAGER", "ROLE_DEPARTMENT_MANAGER",
            "MANAGER", "ROLE_MANAGER",
            "SALES_MANAGER_LEAD", "ROLE_SALES_MANAGER_LEAD",
            "SALES_MANAGER", "ROLE_SALES_MANAGER",
            "SYSTEM_ENGINEER", "ROLE_SYSTEM_ENGINEER",
            "H24", "ROLE_H24",
            "H24_LEAD", "ROLE_H24_LEAD","PMO", "ROLE_PMO"
    };

    private static final String[] COMPANY_DASHBOARD_ROLES = { "MANAGER", "ROLE_MANAGER" };

    private static final String[] CRM_ROLES = {
            "PLATFORM_OWNER", "ROLE_PLATFORM_OWNER",
            "PROJECT_MANAGER", "ROLE_PROJECT_MANAGER",
            "PROJECT_MANAGER_LEAD", "ROLE_PROJECT_MANAGER_LEAD",
            "SALES_MANAGER_LEAD", "ROLE_SALES_MANAGER_LEAD",
            "SALES_MANAGER", "ROLE_SALES_MANAGER",
            "SYSTEM_ENGINEER", "ROLE_SYSTEM_ENGINEER",
            "MANAGER", "ROLE_MANAGER",
            "ORG_ADMIN", "ROLE_ORG_ADMIN",
    };

    // 👈 NOUVEAU : Tableau des rôles autorisés pour le module Ticketing
    // Support staff (SALES_MANAGER_LEAD, H24, H24_LEAD) and CLIENT for the client portal
    private static final String[] TICKET_ROLES = {
            "SALES_MANAGER_LEAD", "ROLE_SALES_MANAGER_LEAD",
            "H24", "ROLE_H24",
            "H24_LEAD", "ROLE_H24_LEAD",
            "CLIENT", "ROLE_CLIENT"
    };

    public SecurityConfig(JwtAuthFilter jwtAuthFilter, CorsConfigurationSource corsConfigurationSource) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.corsConfigurationSource = corsConfigurationSource;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {

        http
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint((request, response, exception) -> writeSecurityError(response,
                                HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized", "Authentication is required."))
                        .accessDeniedHandler((request, response, exception) -> writeSecurityError(response,
                                HttpServletResponse.SC_FORBIDDEN, "Forbidden", "You do not have permission to access this resource.")))
                .authorizeHttpRequests(auth -> auth

                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()

                        .requestMatchers(
                                "/api/auth/password-reset/pending",
                                "/api/auth/password-reset/*/approve",
                                "/api/auth/password-reset/*/reject")
                        .hasAnyAuthority(ORG_ADMIN_ONLY)

                        .requestMatchers(
                                "/api/auth/**",
                                "/ws/tickets/**",
                                "/api/health",
                                "/actuator/health",
                                "/error")
                        .permitAll()

                        .requestMatchers("/api/platform/**")
                        .hasAnyAuthority(PLATFORM_ROLES)

                        .requestMatchers("/api/org-admin/**")
                        .hasAnyAuthority(ORG_ADMIN_ONLY)

                        .requestMatchers("/api/company-dashboard/**")
                        .hasAnyAuthority(COMPANY_DASHBOARD_ROLES)

                        .requestMatchers("/api/admin/**")
                        .hasAnyAuthority(ORG_ADMIN_ROLES)

                        .requestMatchers("/api/customers/**")
                        .hasAnyAuthority(CUSTOMER_PICKER_ROLES)

                        .requestMatchers("/api/crm/**")
                        .hasAnyAuthority(CRM_ROLES)

                        // 👈 NOUVEAU : Mapping explicite pour le module Ticketing
                        .requestMatchers("/api/tickets/**")
                        .hasAnyAuthority(TICKET_ROLES)

                        .requestMatchers(
                                "/api/gm/**",
                                "/api/projects/**",
                                "/api/tasks/**",
                                "/api/resources/**",
                                "/api/suppliers/**",
                                "/api/department/**",
                                "/api/department-dashboard/**",
                                "/api/resource-config/**",
                                "/api/finance/**",
                                "/api/risks/**",
                                "/api/ai/**",
                                // 4D Planning switch (the module's project endpoints sit under /api/projects/**)
                                "/api/four-d/**")
                        .hasAnyAuthority(MANAGER_ROLES)

                        .requestMatchers("/api/employee/**")
                        .hasAnyAuthority(EMPLOYEE_ROLES)
                        .requestMatchers("/api/pmo/**")
                        .hasAnyAuthority(MANAGER_ROLES)  // PMO inclus
                        // Own account settings (language, theme): any signed-in user, scoped to the token's user id
                        .requestMatchers("/api/users/me/**")
                        .authenticated()

                        .anyRequest().authenticated());

        http.addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public AuthenticationManager authenticationManager(AuthenticationConfiguration cfg) throws Exception {
        return cfg.getAuthenticationManager();
    }

    private static void writeSecurityError(
            HttpServletResponse response,
            int status,
            String error,
            String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(
                "{\"timestamp\":\"" + Instant.now() + "\",\"status\":" + status
                        + ",\"error\":\"" + error + "\",\"code\":\"" + (status == HttpServletResponse.SC_UNAUTHORIZED ? "UNAUTHORIZED" : "FORBIDDEN")
                        + "\",\"message\":\"" + message + "\"}");
    }
}
