package com.ercopac.ercopac_tracker.ticketing.web;

import com.ercopac.ercopac_tracker.admin.domain.Customer;
import com.ercopac.ercopac_tracker.admin.repository.CustomerRepository;
import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.repository.ProjectRepository;
import com.ercopac.ercopac_tracker.security.JwtService;
import com.ercopac.ercopac_tracker.ticketing.domain.TicketCustomerEquipment;
import com.ercopac.ercopac_tracker.ticketing.domain.TicketCustomerProject;
import com.ercopac.ercopac_tracker.ticketing.repository.TicketCustomerEquipmentRepository;
import com.ercopac.ercopac_tracker.ticketing.repository.TicketCustomerProjectRepository;
import com.ercopac.ercopac_tracker.ticketing.service.TicketStatusService;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.Role;
import com.ercopac.ercopac_tracker.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// GET /api/tickets returns the NÂ° Commessa (resolvedProjectNumber) whichever way the ticket got it:
// typed by hand, copied from the linked Projectum project, or read from the project of its equipment.
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:ticket_commessa;DB_CLOSE_DELAY=-1;NON_KEYWORDS=VALUE",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.hikari.schema=PUBLIC",
        "spring.jpa.properties.hibernate.default_schema=PUBLIC",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.seed.enabled=false",
        "auth.two-factor.secret=integration-test-two-factor-secret-32-bytes"
})
class TicketListProjectNumberIntegrationTest {

    @Autowired TestRestTemplate restTemplate;
    @Autowired JwtService jwtService;
    @Autowired OrganisationRepository organisations;
    @Autowired UserRepository users;
    @Autowired CustomerRepository customers;
    @Autowired ProjectRepository projects;
    @Autowired TicketCustomerProjectRepository customerProjects;
    @Autowired TicketCustomerEquipmentRepository equipment;
    @Autowired TicketStatusService statuses;

    @Test
    void listShowsTheCommessaOfTicketsCreatedEveryWay() {
        Organisation org = new Organisation();
        org.setName("Commessa Org");
        org.setCode("COMMESSA");
        org = organisations.save(org);
        // New tickets take the default status; without one the list (inner join on status) would show nothing
        statuses.legacy(org, "OPEN");

        AppUser lead = new AppUser("Lead Commessa", "lead@commessa.test", "x", Role.H24_LEAD);
        lead.setOrganisation(org);
        lead = users.save(lead);

        Customer customer = new Customer();
        customer.setOrganisation(org);
        customer.setName("ACME");
        customer.setCustomerCode("ACME");
        customer = customers.save(customer);

        Project project = new Project();
        project.setOrganisation(org);
        project.setCode("P-IT-001");
        project.setName("Line 4 palletizer");
        project.setCustomerEntity(customer);
        project = projects.save(project);

        TicketCustomerProject order = new TicketCustomerProject();
        order.setOrganisation(org);
        order.setCustomer(customer);
        order.setName("2024 retrofit");
        order.setProjectNumber("C-IT-777");
        order = customerProjects.save(order);

        TicketCustomerEquipment robot = new TicketCustomerEquipment();
        robot.setOrganisation(org);
        robot.setCustomer(customer);
        robot.setName("Robot cell");
        robot.setCustomerProject(order);
        robot = equipment.save(robot);

        HttpHeaders auth = new HttpHeaders();
        auth.setBearerAuth(jwtService.generateToken(lead.getId(), lead.getEmail(), List.of("H24_LEAD"), org.getId(), org.getName()));

        create(auth, "Manual commessa", Map.of("customerId", customer.getId(), "projectName", "Historic order", "projectNumber", "C-IT-123"));
        create(auth, "Linked project", Map.of("customerId", customer.getId(), "projectId", project.getId()));
        create(auth, "Equipment only", Map.of("customerId", customer.getId(), "equipmentId", robot.getId()));
        create(auth, "No commessa", Map.of("customerId", customer.getId()));

        ResponseEntity<JsonNode> list = restTemplate.exchange("/api/tickets?size=50", HttpMethod.GET, new HttpEntity<>(auth), JsonNode.class);
        assertThat(list.getStatusCode().is2xxSuccessful()).isTrue();
        Map<String, JsonNode> bySubject = new HashMap<>();
        list.getBody().get("content").forEach(t -> bySubject.put(t.get("subject").asText(), t));
        assertThat(bySubject).as("list: %s", list.getBody()).containsKeys("Manual commessa", "Linked project", "Equipment only", "No commessa");

        assertThat(bySubject.get("Manual commessa").get("resolvedProjectNumber").asText()).isEqualTo("C-IT-123");
        assertThat(bySubject.get("Linked project").get("resolvedProjectNumber").asText()).isEqualTo("P-IT-001");
        assertThat(bySubject.get("Equipment only").get("resolvedProjectNumber").asText()).isEqualTo("C-IT-777");
        assertThat(bySubject.get("No commessa").get("resolvedProjectNumber").isNull()).isTrue();
        // The existing field keeps its meaning (ticket's own project only), so the edit forms are unchanged
        assertThat(bySubject.get("Linked project").get("projectNumber").asText()).isEqualTo("P-IT-001");
        assertThat(bySubject.get("Equipment only").get("projectNumber").isNull()).isTrue();
    }

    private void create(HttpHeaders auth, String subject, Map<String, Object> context) {
        Map<String, Object> body = new HashMap<>(context);
        body.put("subject", subject);
        body.put("description", "Integration test ticket: " + subject);
        body.put("category", "SOFTWARE");
        body.put("priority", "MEDIUM");
        ResponseEntity<JsonNode> created = restTemplate.exchange("/api/tickets", HttpMethod.POST, new HttpEntity<>(body, auth), JsonNode.class);
        assertThat(created.getStatusCode().is2xxSuccessful()).as("create %s: %s", subject, created.getBody()).isTrue();
    }
}
