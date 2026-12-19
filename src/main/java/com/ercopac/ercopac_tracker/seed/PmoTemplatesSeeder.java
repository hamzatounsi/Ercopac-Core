package com.ercopac.ercopac_tracker.seed;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.pmo.domain.PmoTemplate;
import com.ercopac.ercopac_tracker.pmo.repository.PmoTemplateRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

@Component
public class PmoTemplatesSeeder implements CommandLineRunner {

    private final PmoTemplateRepository templateRepo;
    private final OrganisationRepository orgRepo;

    public PmoTemplatesSeeder(PmoTemplateRepository templateRepo, OrganisationRepository orgRepo) {
        this.templateRepo = templateRepo;
        this.orgRepo = orgRepo;
    }

    @Override
    public void run(String... args) {
        if (templateRepo.count() > 0) return;

        Organisation org = orgRepo.findAll().stream().findFirst().orElse(null);
        if (org == null) return;

        String[][] data = {
            {"Project charter", "Plan", "v2.1", "PMO", "Initiation", "Scope, objectives, stakeholders and success criteria signed by the sponsor.", "2"},
            {"Kick-off meeting deck", "Meeting", "v1.4", "PMO", "Initiation", "Standard agenda and slides for the internal and customer kick-off.", "1"},
            {"Gantt standard template", "Plan", "v3.0", "PMO", "Planning", "Standard WBS and schedule with milestones — load it from Gantt › Settings › Templates.", "1"},
            {"Risk register", "Risk", "v1.2", "PMO", "Planning", "Impact × probability scoring, owners and mitigation plans.", "1"},
            {"Monthly project report", "Report", "v2.0", "PMO", "Execution", "Schedule, cost, risks and decisions needed — one page per project.", "1"},
            {"Change request form", "Contract", "v1.1", "PM", "Execution", "Scope change description, cost and time impact, customer approval.", "1"},
            {"FAT checklist", "Checklist", "v1.6", "Quality", "Monitoring", "Factory acceptance test steps and sign-off.", "1"},
            {"Lessons learned workshop", "Meeting", "v1.0", "PMO", "Closing", "Agenda and questions for the end-of-project review.", "1"}
        };

        for (String[] row : data) {
            PmoTemplate t = new PmoTemplate();
            t.setOrganisation(org);
            t.setName(row[0]);
            t.setCategory(row[1]);
            t.setVersion(row[2]);
            t.setOwner(row[3]);
            t.setPhase(row[4]);
            t.setDescription(row[5]);
            t.setUsedInSteps(Integer.parseInt(row[6]));
            t.setActive(true);
            templateRepo.save(t);
        }

        System.out.println("✅ PMO templates seeded successfully (" + data.length + " templates)");
    }
}