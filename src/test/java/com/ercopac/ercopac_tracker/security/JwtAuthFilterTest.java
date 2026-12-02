package com.ercopac.ercopac_tracker.security;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import com.ercopac.ercopac_tracker.user.UserType;
import com.ercopac.ercopac_tracker.admin.domain.Customer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JwtAuthFilterTest {

    @Mock private JwtService jwtService;
    @Mock private UserRepository userRepository;
    @Mock private FilterChain chain;

    private JwtAuthFilter filter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        filter = new JwtAuthFilter(jwtService, userRepository);
    }

    @Test
    void rejectsTokenWhenOrganisationClaimNoLongerMatchesDatabase() throws Exception {
        AppUser user = currentUser(7L, 10L, Role.ORG_ADMIN, true);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(jwtService.extractUserId("token")).thenReturn(7L);
        when(jwtService.extractRoles("token")).thenReturn(List.of("ORG_ADMIN"));
        when(jwtService.extractOrganisationId("token")).thenReturn(99L);
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));

        MockHttpServletResponse response = filter("token");

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("Authentication is no longer valid");
        verify(chain, never()).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void rejectsTokenForDeactivatedUser() throws Exception {
        AppUser user = currentUser(7L, 10L, Role.ORG_ADMIN, false);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));

        MockHttpServletResponse response = filter("token");

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void rejectsOrganisationRoleWithoutTenantContext() throws Exception {
        AppUser user = new AppUser("Admin", "admin@example.com", "hash", Role.ORG_ADMIN);
        ReflectionTestUtils.setField(user, "id", 7L);
        user.setActive(true);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));

        MockHttpServletResponse response = filter("token");

        assertThat(response.getStatus()).isEqualTo(401);
        verify(chain, never()).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void createsAuthoritiesForEveryCurrentRole() throws Exception {
        AppUser user = currentUser(7L, 10L, Role.PROJECT_MANAGER, true);
        user.getRoles().add(Role.SALES_MANAGER);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(jwtService.extractUserId("token")).thenReturn(7L);
        when(jwtService.extractRoles("token")).thenReturn(List.of("PROJECT_MANAGER", "SALES_MANAGER"));
        when(jwtService.extractOrganisationId("token")).thenReturn(10L);
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));

        MockHttpServletResponse response = filter("token");

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(SecurityContextHolder.getContext().getAuthentication().getAuthorities())
                .extracting(authority -> authority.getAuthority())
                .contains("PROJECT_MANAGER", "ROLE_PROJECT_MANAGER", "SALES_MANAGER", "ROLE_SALES_MANAGER");
        verify(chain).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    // ---------- Customer users: Ticketing only ----------

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/projects", "/api/gm/dashboard", "/api/org-admin/users", "/api/crm/organisations/10/opportunities",
            "/api/tasks/5", "/api/planning/projects", "/api/employee/tasks", "/api/admin/customers", "/api/customers/options",
            "/api/ticketsx", "/api/department-dashboard"
    })
    void customerUserIsRefusedOutsideTicketing(String path) throws Exception {
        stubCustomerUser();

        MockHttpServletResponse response = filter("token", path);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("Ticketing");
        verify(chain, never()).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "/api/tickets", "/api/tickets/12", "/api/tickets/chat/contacts", "/api/notifications",
            "/api/notifications/read-all", "/api/users/me/preferences", "/api/auth/me"
    })
    void customerUserReachesTicketingAndOwnAccount(String path) throws Exception {
        stubCustomerUser();

        MockHttpServletResponse response = filter("token", path);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(chain).doFilter(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void internalClientAccountIsNotRestrictedByTheFilter() throws Exception {
        AppUser user = currentUser(7L, 10L, Role.CLIENT, true);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(jwtService.extractUserId("token")).thenReturn(7L);
        when(jwtService.extractRoles("token")).thenReturn(List.of("CLIENT"));
        when(jwtService.extractOrganisationId("token")).thenReturn(10L);
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));

        // URL rules in SecurityConfig still refuse CLIENT on /api/projects; the filter only adds the CUSTOMER rule
        assertThat(filter("token", "/api/projects").getStatus()).isEqualTo(200);
    }

    private void stubCustomerUser() {
        AppUser user = currentUser(7L, 10L, Role.CLIENT, true);
        Customer customer = new Customer();
        ReflectionTestUtils.setField(customer, "id", 3L);
        user.setUserType(UserType.CUSTOMER);
        user.setCustomer(customer);
        when(jwtService.extractUsername("token")).thenReturn("admin@example.com");
        when(jwtService.extractUserId("token")).thenReturn(7L);
        when(jwtService.extractRoles("token")).thenReturn(List.of("CLIENT"));
        when(jwtService.extractOrganisationId("token")).thenReturn(10L);
        when(userRepository.findByEmail1("admin@example.com")).thenReturn(Optional.of(user));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/auth/login", "/api/auth/2fa/verify", "/api/auth/2fa/resend"})
    void signInEndpointsIgnoreAStaleBearerToken(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setServletPath(path);
        request.addHeader("Authorization", "Bearer expired-token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(200);
        verify(chain).doFilter(request, response);
        verify(jwtService, never()).extractUsername(org.mockito.ArgumentMatchers.anyString());
    }

    private MockHttpServletResponse filter(String token, String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setServletPath(path);
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private MockHttpServletResponse filter(String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/org-admin/overview");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private AppUser currentUser(Long userId, Long organisationId, Role role, boolean active) {
        Organisation organisation = new Organisation();
        organisation.setId(organisationId);
        organisation.setName("Tenant");
        organisation.setCode("TENANT");

        AppUser user = new AppUser("Admin", "admin@example.com", "hash", role);
        ReflectionTestUtils.setField(user, "id", userId);
        user.setOrganisation(organisation);
        user.setActive(active);
        return user;
    }
}
