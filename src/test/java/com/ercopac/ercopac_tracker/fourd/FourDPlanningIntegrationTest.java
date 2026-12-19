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
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.repository.ProjectTaskRepository;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 4D Planning end to end over HTTP (isolated H2, real JWTs): upload validation, component tree,
 * task assignments, version replacement with carry-over, and the organisation boundary.
 */
@ActiveProfiles("staging")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "projectum.four-d-planning.enabled=true",
        "projectum.four-d-planning.storage-path=target/test-uploads/cad-models",
        "FRONTEND_BASE_URL=http://localhost:4200",
        "logging.file.name=",
        "ticketing.storage.path=target/test-uploads/tickets",
        "crm.storage.path=target/test-uploads/crm",
        "spring.datasource.url=jdbc:h2:mem:four_d;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class FourDPlanningIntegrationTest {

    static final String STEP = "ISO-10303-21;\nHEADER;\nENDSEC;\nDATA;\nENDSEC;\nEND-ISO-10303-21;\n";

    @Autowired TestRestTemplate rest;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired ProjectRepository projects;
    @Autowired ProjectTaskRepository tasks;
    @Autowired RolePermissionRepository permissions;
    @Autowired JwtService jwtService;

    @MockitoBean TwoFactorCodeSender codeSender;

    String tokenA;
    String tokenB;
    Project projectA;
    Project projectB;
    ProjectTask taskA;
    ProjectTask taskA2;
    ProjectTask taskB;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        Organisation orgA = organisation("A" + suffix);
        Organisation orgB = organisation("B" + suffix);
        AppUser pmA = user("pm.a." + suffix + "@example.test", orgA);
        AppUser pmB = user("pm.b." + suffix + "@example.test", orgB);
        projectA = project("PA" + suffix, orgA, pmA);
        projectB = project("PB" + suffix, orgB, pmB);
        taskA = task(projectA, "Install conveyors");
        taskA2 = task(projectA, "Install sorter");
        taskB = task(projectB, "Other tenant task");
        tokenA = token(pmA);
        tokenB = token(pmB);
    }

    @Test
    void configReportsTheSwitch() {
        ResponseEntity<Map> r = rest.exchange("/api/four-d/config", HttpMethod.GET, auth(tokenA, null), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody()).containsEntry("enabled", true);
    }

    @Test
    void uploadValidatesNameAndContent() {
        assertThat(upload(tokenA, projectA, "notes.txt", STEP).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(tokenA, projectA, "fake.stp", "MZ not a step file").getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(tokenA, projectA, "fake.glb", STEP).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map> ok = upload(tokenA, projectA, "../../etc/Plant Model.step", STEP);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody()).containsEntry("status", "PROCESSING").containsEntry("originalFileName", "Plant Model.step");
    }

    @Test
    void assignmentsFollowModelVersionsAndStayInsideTheProject() {
        long v1 = id(upload(tokenA, projectA, "plant.stp", STEP));
        // root -> line (x2, same name) -> roller
        Map<String, Object> tree = tree(List.of("p1", "p1/10", "p1/11", "p1/10/20"),
                List.of("Plant", "Line", "Line", "Roller"), List.of(-1, 0, 0, 1));
        ResponseEntity<Map> processed = rest.exchange(models(projectA) + "/" + v1 + "/components", HttpMethod.PUT,
                auth(tokenA, tree), Map.class);
        assertThat(processed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(asMap(processed.getBody().get("model"))).containsEntry("status", "READY").containsEntry("active", true);

        // a second tree for the same version is refused
        assertThat(rest.exchange(models(projectA) + "/" + v1 + "/components", HttpMethod.PUT, auth(tokenA, tree), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // assign the two duplicate-named lines (distinct keys) to one task
        ResponseEntity<List> assigned = rest.exchange(assignments(projectA, v1), HttpMethod.PUT,
                auth(tokenA, Map.of("taskId", taskA.getId(), "componentKeys", List.of("p1/10", "p1/11"))), List.class);
        assertThat(assigned.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(assigned.getBody()).hasSize(2);
        // reassigning moves a component instead of duplicating it
        rest.exchange(assignments(projectA, v1), HttpMethod.PUT,
                auth(tokenA, Map.of("taskId", taskA2.getId(), "componentKeys", List.of("p1/11"))), List.class);
        assertThat(listAssignments(tokenA, projectA, v1)).hasSize(2);

        // invalid associations
        assertThat(rest.exchange(assignments(projectA, v1), HttpMethod.PUT,
                auth(tokenA, Map.of("taskId", taskB.getId(), "componentKeys", List.of("p1/10"))), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(rest.exchange(assignments(projectA, v1), HttpMethod.PUT,
                auth(tokenA, Map.of("taskId", taskA.getId(), "componentKeys", List.of("p9/unknown"))), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // another organisation sees nothing: project, file, assignments, or the model through its own project
        assertThat(rest.exchange(models(projectA), HttpMethod.GET, auth(tokenB, null), String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(models(projectA) + "/" + v1 + "/file", HttpMethod.GET, auth(tokenB, null), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(assignments(projectA, v1), HttpMethod.GET, auth(tokenB, null), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(assignments(projectB, v1), HttpMethod.GET, auth(tokenB, null), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(rest.exchange(models(projectB) + "/" + v1, HttpMethod.DELETE, auth(tokenB, null), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // the owner downloads the stored bytes
        ResponseEntity<String> file = rest.exchange(models(projectA) + "/" + v1 + "/file", HttpMethod.GET, auth(tokenA, null), String.class);
        assertThat(file.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(file.getBody()).isEqualTo(STEP);

        // version 2 with new keys but the same structure: assignments carry over by name path
        long v2 = id(upload(tokenA, projectA, "plant-rev-b.stp", STEP));
        Map<String, Object> tree2 = tree(List.of("p5", "p5/70", "p5/71", "p5/70/90"),
                List.of("Plant", "Line", "Line", "Roller"), List.of(-1, 0, 0, 1));
        ResponseEntity<Map> processed2 = rest.exchange(models(projectA) + "/" + v2 + "/components", HttpMethod.PUT,
                auth(tokenA, tree2), Map.class);
        assertThat(processed2.getBody()).containsEntry("carriedOverAssignments", 2);
        List<Map<String, Object>> carried = listAssignments(tokenA, projectA, v2);
        assertThat(carried).extracting(a -> a.get("componentKey")).containsExactlyInAnyOrder("p5/70", "p5/71");
        assertThat(carried).filteredOn(a -> "p5/71".equals(a.get("componentKey")))
                .extracting(a -> ((Number) a.get("taskId")).longValue()).containsExactly(taskA2.getId());

        // the archived version is read-only
        assertThat(rest.exchange(assignments(projectA, v1), HttpMethod.PUT,
                auth(tokenA, Map.of("taskId", taskA.getId(), "componentKeys", List.of("p1/10"))), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // unassign, then delete v2: v1 becomes active again
        ResponseEntity<Map> removed = rest.exchange(assignments(projectA, v2) + "/remove", HttpMethod.POST,
                auth(tokenA, Map.of("componentKeys", List.of("p5/70"))), Map.class);
        assertThat(removed.getBody()).containsEntry("removed", 1);
        assertThat(rest.exchange(models(projectA) + "/" + v2, HttpMethod.DELETE, auth(tokenA, null), String.class)
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        ResponseEntity<List> list = rest.exchange(models(projectA), HttpMethod.GET, auth(tokenA, null), List.class);
        assertThat(list.getBody()).hasSize(1);
        assertThat(asMap(list.getBody().get(0))).containsEntry("active", true).containsEntry("versionNumber", 1);
    }

    @Test
    void rejectsMalformedTrees() {
        long v = id(upload(tokenA, projectA, "plant.stp", STEP));
        Map<String, Object> forwardParent = tree(List.of("a", "b"), List.of("A", "B"), List.of(1, -1));
        assertThat(rest.exchange(models(projectA) + "/" + v + "/components", HttpMethod.PUT, auth(tokenA, forwardParent), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        Map<String, Object> duplicateKeys = tree(List.of("a", "a"), List.of("A", "B"), List.of(-1, 0));
        assertThat(rest.exchange(models(projectA) + "/" + v + "/components", HttpMethod.PUT, auth(tokenA, duplicateKeys), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // ------------------------------------------------------------------ helpers

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return (Map<String, Object>) value;
    }

    private List<Map<String, Object>> listAssignments(String token, Project project, long modelId) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> body = rest.exchange(assignments(project, modelId), HttpMethod.GET, auth(token, null), List.class).getBody();
        return body;
    }

    private static Map<String, Object> tree(List<String> keys, List<String> names, List<Integer> parents) {
        return Map.of("lengthUnit", "mm", "keys", keys, "names", names, "parents", parents,
                "geometry", keys.stream().map(k -> true).toList());
    }

    private static String models(Project p) {
        return "/api/projects/" + p.getId() + "/four-d/models";
    }

    private static String assignments(Project p, long modelId) {
        return models(p) + "/" + modelId + "/assignments";
    }

    private static long id(ResponseEntity<Map> r) {
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        return ((Number) r.getBody().get("id")).longValue();
    }

    private ResponseEntity<Map> upload(String token, Project project, String fileName, String content) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", new ByteArrayResource(content.getBytes(StandardCharsets.US_ASCII)) {
            @Override
            public String getFilename() {
                return fileName;
            }
        });
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        return rest.exchange(models(project), HttpMethod.POST, new HttpEntity<>(body, headers), Map.class);
    }

    private static HttpEntity<Object> auth(String token, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        headers.setContentType(MediaType.APPLICATION_JSON);
        return new HttpEntity<>(body, headers);
    }

    private Organisation organisation(String code) {
        Organisation o = new Organisation();
        o.setName("Org " + code);
        o.setCode(code);
        o = organisations.save(o);
        for (PermissionModule module : List.of(PermissionModule.PLANNING, PermissionModule.TASKS)) {
            RolePermission p = new RolePermission();
            p.setOrganisation(o);
            p.setRole(Role.PROJECT_MANAGER);
            p.setModule(module);
            p.setCanRead(true);
            p.setCanWrite(true);
            permissions.save(p);
        }
        return o;
    }

    private AppUser user(String email, Organisation organisation) {
        AppUser user = new AppUser("PM " + email, email, "{noop}unused", Role.PROJECT_MANAGER);
        user.setOrganisation(organisation);
        return users.save(user);
    }

    private Project project(String code, Organisation organisation, AppUser manager) {
        Project p = new Project();
        p.setCode(code);
        p.setName("Project " + code);
        p.setOrganisation(organisation);
        p.setProjectManagerId(manager.getId());
        return projects.save(p);
    }

    private ProjectTask task(Project project, String name) {
        ProjectTask t = new ProjectTask();
        t.setProjectId(project.getId());
        t.setOrganisationId(project.getOrganisation().getId());
        t.setName(name);
        t.setPlannedStart(LocalDate.of(2027, 1, 4));
        t.setPlannedEnd(LocalDate.of(2027, 1, 29));
        return tasks.save(t);
    }

    private String token(AppUser user) {
        return jwtService.generateToken(user.getId(), user.getEmail(), user.getFullName(),
                user.getRoles().stream().map(Enum::name).sorted().toList(), user.getOrganisation().getId(),
                user.getOrganisation().getName(), user.getUserType().name(), user.getAuthVersion(), 3_600_000L);
    }
}
