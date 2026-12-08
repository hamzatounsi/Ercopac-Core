package com.ercopac.ercopac_tracker.ticketing.service;

import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.ticketing.domain.Ticket;
import com.ercopac.ercopac_tracker.ticketing.domain.TicketCustomerEquipment;
import com.ercopac.ercopac_tracker.ticketing.domain.TicketCustomerProject;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

// N° Commessa of a ticket: the number entered on the ticket wins, then the linked project, then the equipment's project
class TicketProjectNumbersTest {

    @Test
    void manualOnly() {
        Ticket t = new Ticket();
        t.setProjectName("Old line revamp");
        t.setProjectNumber("C-2023-117");

        assertThat(TicketProjectNumbers.resolve(t)).isEqualTo("C-2023-117");
        assertThat(TicketProjectNumbers.savedOrLinked(t)).isEqualTo("C-2023-117");
    }

    @Test
    void automaticOnlyFromTheLinkedProject() {
        Ticket t = new Ticket();
        t.setProject(project("P-2026-004"));

        assertThat(TicketProjectNumbers.resolve(t)).isEqualTo("P-2026-004");
        assertThat(TicketProjectNumbers.savedOrLinked(t)).isEqualTo("P-2026-004");
    }

    @Test
    void bothSetTheNumberOnTheTicketWins() {
        Ticket t = new Ticket();
        t.setProject(project("P-2026-004"));
        t.setProjectNumber("C-2023-117");
        t.setEquipment(equipment(project("P-EQUIP"), null));

        assertThat(TicketProjectNumbers.resolve(t)).isEqualTo("C-2023-117");
    }

    @Test
    void neitherSet() {
        Ticket t = new Ticket();

        assertThat(TicketProjectNumbers.resolve(t)).isNull();
        assertThat(TicketProjectNumbers.savedOrLinked(t)).isNull();
    }

    @Test
    void linkedProjectOfTheProjectsTabGivesItsNumberAndHidesTheEquipmentOne() {
        Ticket t = new Ticket();
        t.setCustomerProject(customerProject("C-2026-900"));
        t.setEquipment(equipment(project("P-EQUIP"), null));

        assertThat(TicketProjectNumbers.savedOrLinked(t)).isEqualTo("C-2026-900");
        assertThat(TicketProjectNumbers.resolve(t)).isEqualTo("C-2026-900");

        t.getCustomerProject().setProjectNumber(null);
        assertThat(TicketProjectNumbers.resolve(t)).isNull();
    }

    @Test
    void blankNumberOnTheTicketFallsBackToTheLinkedProject() {
        Ticket t = new Ticket();
        t.setProject(project("P-2026-004"));
        t.setProjectNumber("   ");

        assertThat(TicketProjectNumbers.resolve(t)).isEqualTo("P-2026-004");
    }

    @Test
    void automaticOnlyFromTheEquipmentProject() {
        Ticket projectum = new Ticket();
        projectum.setEquipment(equipment(project("P-EQUIP"), null));
        Ticket manual = new Ticket();
        manual.setEquipment(equipment(null, customerProject("C-2024-031")));

        assertThat(TicketProjectNumbers.resolve(projectum)).isEqualTo("P-EQUIP");
        assertThat(TicketProjectNumbers.resolve(manual)).isEqualTo("C-2024-031");
        // projectNumber (used by the edit forms) stays limited to the ticket's own project
        assertThat(TicketProjectNumbers.savedOrLinked(projectum)).isNull();
    }

    @Test
    void equipmentIsIgnoredWhenTheTicketHasItsOwnProjectWithoutNumber() {
        Ticket t = new Ticket();
        t.setProjectName("Manual project without number");
        t.setEquipment(equipment(project("P-EQUIP"), null));

        assertThat(TicketProjectNumbers.resolve(t)).isNull();
    }

    @Test
    void equipmentWithoutProjectGivesNothing() {
        Ticket t = new Ticket();
        t.setEquipment(equipment(null, null));

        assertThat(TicketProjectNumbers.resolve(t)).isNull();
    }

    private static Project project(String code) {
        Project p = new Project();
        p.setCode(code);
        p.setName("Project " + code);
        return p;
    }

    private static TicketCustomerProject customerProject(String number) {
        TicketCustomerProject p = new TicketCustomerProject();
        p.setName("Order " + number);
        p.setProjectNumber(number);
        return p;
    }

    private static TicketCustomerEquipment equipment(Project project, TicketCustomerProject customerProject) {
        TicketCustomerEquipment e = new TicketCustomerEquipment();
        e.setName("Palletizer");
        e.setProject(project);
        e.setCustomerProject(customerProject);
        return e;
    }
}
