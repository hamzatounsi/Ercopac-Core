package com.ercopac.ercopac_tracker.fourd;

import com.ercopac.ercopac_tracker.auth.twofactor.TwoFactorCodeSender;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule;
import com.ercopac.ercopac_tracker.platform_permissions.domain.RolePermission;
import com.ercopac.ercopac_tracker.platform_permissions.repository.RolePermissionRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.repository.ProjectRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** With the default configuration the 4D Planning API does not exist for anyone. */
@ActiveProfiles("staging")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "FRONTEND_BASE_URL=http://localhost:4200",
        "logging.file.name=",
        "ticketing.storage.path=target/test-uploads/tickets",
        "crm.storage.path=target/test-uploads/crm",
        "spring.datasource.url=jdbc:h2:mem:four_d_off;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class FourDPlanningDisabledIntegrationTest {

    @Autowired TestRestTemplate rest;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired ProjectRepository projects;
    @Autowired RolePermissionRepository permissions;
    @Autowired JwtService jwtService;

    @MockitoBean TwoFactorCodeSender codeSender;

    @Test
    void everyEndpointAnswersNotFoundAndConfigSaysDisabled() {
        Organisation org = new Organisation();
        org.setName("Org off");
        org.setCode("OFF" + System.nanoTime());
        org = organisations.save(org);
        RolePermission p = new RolePermission();
        p.setOrganisation(org);
        p.setRole(Role.PROJECT_MANAGER);
        p.setModule(PermissionModule.PLANNING);
        p.setCanRead(true);
        p.setCanWrite(true);
        permissions.save(p);
        AppUser pm = new AppUser("PM off", "pm.off" + System.nanoTime() + "@example.test", "{noop}x", Role.PROJECT_MANAGER);
        pm.setOrganisation(org);
        pm = users.save(pm);
        Project project = new Project();
        project.setCode("POFF" + System.nanoTime());
        project.setName("Project off");
        project.setOrganisation(org);
        project.setProjectManagerId(pm.getId());
        project = projects.save(project);

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwtService.generateToken(pm.getId(), pm.getEmail(), pm.getFullName(), List.of("PROJECT_MANAGER"),
                org.getId(), org.getName(), "INTERNAL", pm.getAuthVersion(), 3_600_000L));
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<Map> config = rest.exchange("/api/four-d/config", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
        assertThat(config.getBody()).containsEntry("enabled", false);

        String base = "/api/projects/" + project.getId() + "/four-d/models";
        assertThat(rest.exchange(base, HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(base + "/1/assignments", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(base + "/1/file", HttpMethod.GET, new HttpEntity<>(headers), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
