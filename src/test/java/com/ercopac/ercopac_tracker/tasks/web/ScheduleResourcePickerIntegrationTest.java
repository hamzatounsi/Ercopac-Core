package com.ercopac.ercopac_tracker.tasks.web;

import com.ercopac.ercopac_tracker.department.domain.Department;
import com.ercopac.ercopac_tracker.department.repository.DepartmentRepository;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule;
import com.ercopac.ercopac_tracker.platform_permissions.domain.RolePermission;
import com.ercopac.ercopac_tracker.platform_permissions.repository.RolePermissionRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.repository.ProjectRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.seed.RoleDatabaseCompatibilityMigration;
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.repository.ProjectTaskRepository;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.ResourceType;
import com.ercopac.ercopac_tracker.user.ResourceTypeRepository;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import com.ercopac.ercopac_tracker.user.domain.Supplier;
import com.ercopac.ercopac_tracker.user.repository.SupplierRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Resources tab of the Gantt bottom panel: the endpoints behind the "+ new resource" and "+ new supplier" pickers
 * (GET /api/resource-types, /api/projects/{id}/tasks/resource-users, /api/projects/{id}/tasks/{taskId}/resources/suppliers),
 * for a project manager and a department manager, and the schedule endpoint of the same page.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:schedule_pickers;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.seed.enabled=false",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScheduleResourcePickerIntegrationTest {

    // Unrelated legacy-role startup migration: since 'PMO' was added to its SQL (not a Role value) it no longer
    // runs on H2, which stops every @SpringBootTest context. The pickers do not depend on it.
    @MockBean RoleDatabaseCompatibilityMigration roleDatabaseCompatibilityMigration;

    @Autowired TestRestTemplate restTemplate;
    @Autowired JwtService jwtService;
    @Autowired OrganisationRepository organisations;
    @Autowired DepartmentRepository departments;
    @Autowired ResourceTypeRepository resourceTypes;
    @Autowired UserRepository users;
    @Autowired SupplierRepository suppliers;
    @Autowired ProjectRepository projects;
    @Autowired ProjectTaskRepository tasks;
    @Autowired RolePermissionRepository permissions;

    private AppUser gm;
    private AppUser otherGm;
    private AppUser departmentManager;
    private Project project;
    private ProjectTask activity;
    private Project otherGmProject;
    private Project foreignProject;
    private ProjectTask foreignActivity;

    @BeforeAll
    void seed() {
        Organisation org = organisation("Picker Org", "PICKER");
        Department eng = departments.save(new Department("ENG", "Engineering", org));
        Department qa = departments.save(new Department("QA", "Quality", org));
        Department ops = departments.save(new Department("OPS", "Operations", org));
        ResourceType engType = type(org, "ENG_SPEC", eng);
        ResourceType qaType = type(org, "QA_SPEC", qa);
        ResourceType pmType = type(org, "PM", ops);
        ResourceType dmType = type(org, "DEPT_MGR", eng);

        gm = user(org, "Gm Picker", "gm@picker.test", Role.PROJECT_MANAGER, ops, pmType, true, true);
        otherGm = user(org, "Other Gm", "other.gm@picker.test", Role.PROJECT_MANAGER, ops, pmType, true, true);
        departmentManager = user(org, "Dm Picker", "dm@picker.test", Role.DEPARTMENT_MANAGER, eng, dmType, true, true);
        user(org, "Eng One", "eng1@picker.test", Role.EMPLOYEE, eng, engType, true, true);
        user(org, "Eng Two", "eng2@picker.test", Role.EMPLOYEE, eng, engType, true, true);
        user(org, "Qa One", "qa1@picker.test", Role.EMPLOYEE, qa, qaType, true, true);
        user(org, "Eng Inactive", "eng.off@picker.test", Role.EMPLOYEE, eng, engType, false, true);
        user(org, "Eng External", "eng.ext@picker.test", Role.EMPLOYEE, eng, engType, true, false);

        supplier(org, "Eng Subcon", engType, true);
        supplier(org, "Qa Lab", qaType, true);
        supplier(org, "Eng Closed", engType, false);

        grant(org, Role.PROJECT_MANAGER, PermissionModule.TASKS, PermissionModule.RESOURCES, PermissionModule.SUPPLIERS);
        grant(org, Role.DEPARTMENT_MANAGER, PermissionModule.TASKS, PermissionModule.RESOURCES);

        project = project(org, "PICK-001", gm);
        activity = activity(project);
        otherGmProject = project(org, "PICK-002", otherGm);
        activity(otherGmProject);

        Organisation foreign = organisation("Foreign Org", "FOREIGN");
        ResourceType foreignType = type(foreign, "ENG_SPEC", null);
        AppUser foreignGm = user(foreign, "Foreign Gm", "gm@foreign.test", Role.PROJECT_MANAGER, null, foreignType, true, true);
        user(foreign, "Foreign Eng", "eng@foreign.test", Role.EMPLOYEE, null, foreignType, true, true);
        supplier(foreign, "Foreign Subcon", foreignType, true);
        foreignProject = project(foreign, "FOREIGN-001", foreignGm);
        foreignActivity = activity(foreignProject);
    }

    @Test
    void projectManagerGetsEveryActiveInternalResourceAndSupplierWithTheirTypeCodes() {
        HttpHeaders auth = auth(gm, "PROJECT_MANAGER");

        assertThat(codes(get(auth, "/api/resource-types"), "code"))
                .contains("ENG_SPEC", "QA_SPEC", "PM", "DEPT_MGR")
                .doesNotHaveDuplicates();

        Map<String, String> resources = byName(get(auth, resourceUsersUrl(project)), "fullName", "resourceType");
        assertThat(resources).containsEntry("ENG ONE", "ENG_SPEC").containsEntry("ENG TWO", "ENG_SPEC")
                .containsEntry("QA ONE", "QA_SPEC").containsEntry("DM PICKER", "DEPT_MGR")
                .doesNotContainKeys("ENG INACTIVE", "ENG EXTERNAL", "FOREIGN ENG");

        Map<String, String> supplierTypes = byName(get(auth, suppliersUrl(project, activity)), "name", "resourceTypeCodes");
        assertThat(supplierTypes).containsOnly(Map.entry("ENG SUBCON", "[\"ENG_SPEC\"]"), Map.entry("QA LAB", "[\"QA_SPEC\"]"));
    }

    @Test
    void departmentManagerGetsAllResourcesAndOnlyTheSuppliersOfTheirDepartmentTypes() {
        HttpHeaders auth = auth(departmentManager, "DEPARTMENT_MANAGER");

        assertThat(codes(get(auth, "/api/resource-types"), "code")).contains("ENG_SPEC", "QA_SPEC");

        Map<String, String> resources = byName(get(auth, resourceUsersUrl(project)), "fullName", "resourceType");
        assertThat(resources).containsEntry("ENG ONE", "ENG_SPEC").containsEntry("ENG TWO", "ENG_SPEC")
                .containsEntry("QA ONE", "QA_SPEC")
                .doesNotContainKeys("ENG INACTIVE", "ENG EXTERNAL", "FOREIGN ENG");

        // Department scope: ENG manager sees the suppliers of the ENG department's resource types only
        Map<String, String> supplierTypes = byName(get(auth, suppliersUrl(project, activity)), "name", "resourceTypeCodes");
        assertThat(supplierTypes).containsOnly(Map.entry("ENG SUBCON", "[\"ENG_SPEC\"]"));
    }

    @Test
    void scheduleIsRefusedLikeItsPickersForAProjectOfAnotherOrganisation() {
        for (HttpHeaders auth : List.of(auth(gm, "PROJECT_MANAGER"), auth(departmentManager, "DEPARTMENT_MANAGER"))) {
            assertThat(status(auth, "/api/projects/" + foreignProject.getId() + "/schedule")).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(status(auth, resourceUsersUrl(foreignProject))).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(status(auth, suppliersUrl(foreignProject, foreignActivity))).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    void scheduleFollowsTheProjectAccessRuleOfItsPickers() {
        HttpHeaders gmAuth = auth(gm, "PROJECT_MANAGER");
        assertThat(status(gmAuth, "/api/projects/" + project.getId() + "/schedule")).isEqualTo(HttpStatus.OK);
        // A project manager only opens their own projects (ProjectAccessService), schedule included
        assertThat(status(gmAuth, "/api/projects/" + otherGmProject.getId() + "/schedule")).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(status(gmAuth, resourceUsersUrl(otherGmProject))).isEqualTo(HttpStatus.BAD_REQUEST);
        // A department manager opens every project of the organisation
        HttpHeaders dmAuth = auth(departmentManager, "DEPARTMENT_MANAGER");
        assertThat(status(dmAuth, "/api/projects/" + otherGmProject.getId() + "/schedule")).isEqualTo(HttpStatus.OK);
        assertThat(status(dmAuth, resourceUsersUrl(otherGmProject))).isEqualTo(HttpStatus.OK);
    }

    // ---------------------------------------------------------------- helpers

    private String resourceUsersUrl(Project p) {
        return "/api/projects/" + p.getId() + "/tasks/resource-users";
    }

    private String suppliersUrl(Project p, ProjectTask t) {
        return "/api/projects/" + p.getId() + "/tasks/" + t.getId() + "/resources/suppliers";
    }

    private JsonNode get(HttpHeaders auth, String url) {
        ResponseEntity<JsonNode> response = restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(auth), JsonNode.class);
        assertThat(response.getStatusCode()).as("GET %s -> %s", url, response.getBody()).isEqualTo(HttpStatus.OK);
        return response.getBody();
    }

    private HttpStatus status(HttpHeaders auth, String url) {
        return HttpStatus.valueOf(restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(auth), String.class)
                .getStatusCode().value());
    }

    private static List<String> codes(JsonNode array, String field) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.get(field).asText()));
        return values;
    }

    private static Map<String, String> byName(JsonNode array, String nameField, String valueField) {
        Map<String, String> values = new LinkedHashMap<>();
        array.forEach(node -> {
            JsonNode value = node.get(valueField);
            values.put(node.get(nameField).asText(), value.isTextual() ? value.asText() : value.toString());
        });
        return values;
    }

    private HttpHeaders auth(AppUser user, String role) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwtService.generateToken(user.getId(), user.getEmail(), List.of(role),
                user.getOrganisation().getId(), user.getOrganisation().getName()));
        return headers;
    }

    private Organisation organisation(String name, String code) {
        Organisation org = new Organisation();
        org.setName(name);
        org.setCode(code);
        return organisations.save(org);
    }

    private ResourceType type(Organisation org, String code, Department department) {
        ResourceType type = new ResourceType(code, code, org);
        type.setDepartment(department);
        type.setActive(true);
        type.setAssignable(true);
        return resourceTypes.save(type);
    }

    private AppUser user(Organisation org, String name, String email, Role role, Department department,
                         ResourceType type, boolean active, boolean internal) {
        AppUser user = new AppUser(name, email, "x", role);
        user.setOrganisation(org);
        user.setDepartment(department);
        user.setDepartmentCode(department == null ? null : department.getCode());
        user.setResourceType(type);
        user.setActive(active);
        user.setInternalUser(internal);
        return users.save(user);
    }

    private void supplier(Organisation org, String name, ResourceType type, boolean active) {
        Supplier supplier = new Supplier();
        supplier.setOrganisation(org);
        supplier.setName(name);
        supplier.setActive(active);
        supplier.setResourceTypes(new LinkedHashSet<>(Set.of(type)));
        suppliers.save(supplier);
    }

    private void grant(Organisation org, Role role, PermissionModule... modules) {
        for (PermissionModule module : EnumSet.of(modules[0], modules)) {
            RolePermission permission = new RolePermission();
            permission.setOrganisation(org);
            permission.setRole(role);
            permission.setModule(module);
            permission.setCanRead(true);
            permission.setCanWrite(true);
            permissions.save(permission);
        }
    }

    private Project project(Organisation org, String code, AppUser manager) {
        Project p = new Project();
        p.setOrganisation(org);
        p.setCode(code);
        p.setName(code);
        p.setProjectManagerId(manager.getId());
        return projects.save(p);
    }

    private ProjectTask activity(Project p) {
        ProjectTask task = new ProjectTask();
        task.setProjectId(p.getId());
        task.setOrganisationId(p.getOrganisation().getId());
        task.setName("Activity of " + p.getCode());
        task.setTaskType("ACTIVITY");
        task.setDisplayOrder(1);
        return tasks.save(task);
    }
}
