package com.ercopac.ercopac_tracker.ticketing.web;

import com.ercopac.ercopac_tracker.admin.domain.Customer;
import com.ercopac.ercopac_tracker.admin.repository.CustomerRepository;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.repository.ProjectRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.ticketing.service.TicketStatusService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// Settings > Customers > new customer > new project (Projects tab), then Ticketing > new ticket: the project is offered for
// that customer, the ticket keeps the link and the list shows its number as N° Commessa. Projectum projects still work.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ticket_customer_project_flow;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.seed.enabled=false",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class TicketCustomerProjectFlowIntegrationTest {

    @Autowired TestRestTemplate restTemplate;
    @Autowired JwtService jwtService;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired CustomerRepository customers;
    @Autowired ProjectRepository projects;
    @Autowired TicketStatusService statuses;

    private HttpHeaders auth;
    private Organisation org;

    @BeforeEach
    void setUp() {
        String suffix = Long.toString(System.nanoTime());
        org = new Organisation();
        org.setName("Flow Org " + suffix);
        org.setCode("FLOW" + suffix);
        org = organisations.save(org);
        statuses.legacy(org, "OPEN");

        AppUser lead = new AppUser("Lead Flow", "lead" + suffix + "@flow.test", "x", Role.H24_LEAD);
        lead.setOrganisation(org);
        lead = users.save(lead);
        auth = new HttpHeaders();
        auth.setBearerAuth(jwtService.generateToken(lead.getId(), lead.getEmail(), List.of("H24_LEAD"), org.getId(), org.getName()));
    }

    @Test
    void projectAddedInSettingsIsOfferedLinkedAndShownAsCommessa() {
        long customerId = post("/api/tickets/customers", Map.of("code", "NEWCO", "name", "New Co")).get("id").asLong();
        long projectId = post("/api/tickets/customers/" + customerId + "/projects", Map.of("name", "Line 9", "projectNumber", "C-NEW-900", "year", 2026)).get("id").asLong();

        // Project dropdown of the ticket form for that customer
        JsonNode options = get("/api/tickets/form-options?customerId=" + customerId);
        assertThat(options.get("customerId").asLong()).isEqualTo(customerId);
        JsonNode offered = find(options.get("projects"), projectId);
        assertThat(offered).as("projects: %s", options.get("projects")).isNotNull();
        assertThat(offered.get("manual").asBoolean()).isTrue();
        assertThat(offered.get("code").asText()).isEqualTo("C-NEW-900");

        JsonNode created = post("/api/tickets", ticket("Ticket on new project", Map.of("customerId", customerId, "customerProjectId", projectId)));
        assertThat(created.get("ticket").get("customerProjectId").asLong()).isEqualTo(projectId);
        assertThat(created.get("ticket").get("project").get("name").asText()).isEqualTo("Line 9");

        JsonNode row = row("Ticket on new project");
        assertThat(row.get("resolvedProjectNumber").asText()).isEqualTo("C-NEW-900");
        assertThat(row.get("projectNumber").asText()).isEqualTo("C-NEW-900");
        assertThat(row.get("projectYear").asInt()).isEqualTo(2026);

        // A project referenced by tickets is not deleted from under them
        ResponseEntity<JsonNode> delete = restTemplate.exchange("/api/tickets/customers/" + customerId + "/projects/" + projectId, HttpMethod.DELETE, new HttpEntity<>(auth), JsonNode.class);
        assertThat(delete.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void projectumProjectsAreStillOfferedAndLinked() {
        Customer customer = new Customer();
        customer.setOrganisation(org);
        customer.setName("OLD CO");
        customer.setCustomerCode("OLDCO");
        customer = customers.save(customer);
        Project project = new Project();
        project.setOrganisation(org);
        project.setCode("P-OLD-001");
        project.setName("Legacy line");
        project.setCustomerEntity(customer);
        project = projects.save(project);

        JsonNode offered = find(get("/api/tickets/form-options?customerId=" + customer.getId()).get("projects"), project.getId());
        assertThat(offered).isNotNull();
        assertThat(offered.get("manual").asBoolean()).isFalse();

        post("/api/tickets", ticket("Ticket on Projectum project", Map.of("customerId", customer.getId(), "projectId", project.getId())));
        JsonNode row = row("Ticket on Projectum project");
        assertThat(row.get("resolvedProjectNumber").asText()).isEqualTo("P-OLD-001");
        assertThat(row.get("customerProjectId").isNull()).isTrue();
    }

    @Test
    void projectOfAnotherCustomerIsRejectedAndNotOffered() {
        long first = post("/api/tickets/customers", Map.of("code", "FIRST", "name", "First Co")).get("id").asLong();
        long second = post("/api/tickets/customers", Map.of("code", "SECOND", "name", "Second Co")).get("id").asLong();
        long projectOfFirst = post("/api/tickets/customers/" + first + "/projects", Map.of("name", "First line", "projectNumber", "C-1")).get("id").asLong();

        assertThat(find(get("/api/tickets/form-options?customerId=" + second).get("projects"), projectOfFirst)).isNull();
        ResponseEntity<JsonNode> response = restTemplate.exchange("/api/tickets", HttpMethod.POST,
                new HttpEntity<>(ticket("Wrong customer", Map.of("customerId", second, "customerProjectId", projectOfFirst)), auth), JsonNode.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private Map<String, Object> ticket(String subject, Map<String, Object> context) {
        Map<String, Object> body = new HashMap<>(context);
        body.put("subject", subject);
        body.put("description", "Integration test ticket: " + subject);
        body.put("category", "SOFTWARE");
        body.put("priority", "MEDIUM");
        return body;
    }

    private JsonNode row(String subject) {
        JsonNode list = get("/api/tickets?size=50");
        List<String> subjects = new ArrayList<>();
        for (JsonNode t : list.get("content")) {
            if (subject.equals(t.get("subject").asText())) return t;
            subjects.add(t.get("subject").asText());
        }
        throw new AssertionError("Ticket " + subject + " not in the list: " + subjects);
    }

    private static JsonNode find(JsonNode items, long id) {
        for (JsonNode p : items) if (p.get("id").asLong() == id) return p;
        return null;
    }

    private JsonNode get(String url) {
        ResponseEntity<JsonNode> r = restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(auth), JsonNode.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).as("GET %s: %s", url, r.getBody()).isTrue();
        return r.getBody();
    }

    private JsonNode post(String url, Map<String, Object> body) {
        ResponseEntity<JsonNode> r = restTemplate.exchange(url, HttpMethod.POST, new HttpEntity<>(body, auth), JsonNode.class);
        assertThat(r.getStatusCode().is2xxSuccessful()).as("POST %s: %s", url, r.getBody()).isTrue();
        return r.getBody();
    }
}
