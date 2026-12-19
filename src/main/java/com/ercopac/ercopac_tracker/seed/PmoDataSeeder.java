package com.ercopac.ercopac_tracker.seed;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.pmo.domain.PmoPhase;
import com.ercopac.ercopac_tracker.pmo.domain.PmoStep;
import com.ercopac.ercopac_tracker.pmo.repository.PmoPhaseRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

@Component
public class PmoDataSeeder implements CommandLineRunner {

    private final PmoPhaseRepository phaseRepo;
    private final OrganisationRepository orgRepo;

    public PmoDataSeeder(PmoPhaseRepository phaseRepo, OrganisationRepository orgRepo) {
        this.phaseRepo = phaseRepo;
        this.orgRepo = orgRepo;
    }

    @Override
    public void run(String... args) {
        if (phaseRepo.count() > 0) return;

        Organisation org = orgRepo.findAll().stream().findFirst().orElse(null);
        if (org == null) return;

        // Phase 1 : Initiation
        PmoPhase p1 = new PmoPhase();
        p1.setOrganisation(org);
        p1.setDisplayOrder(1);
        p1.setName("Initiation");
        p1.setColor("blue");
        p1.setPurpose("Confirm the business case, the team and the contract scope.");
        p1.setGate("G1 · Project approved");
        phaseRepo.save(p1);

        addStep(p1, 1, "Hand-over from Sales", "PM", "Signed contract & sales hand-over notes", null, true);
        addStep(p1, 2, "Write the project charter", "PM", "Project charter", "Project charter", true);
        addStep(p1, 3, "Internal & customer kick-off", "PM", "Kick-off minutes", "Kick-off meeting deck", true);

        // Phase 2 : Planning
        PmoPhase p2 = new PmoPhase();
        p2.setOrganisation(org);
        p2.setDisplayOrder(2);
        p2.setName("Planning");
        p2.setColor("green");
        p2.setPurpose("Define scope, schedule, budget and risks.");
        p2.setGate("G2 · Baseline frozen");
        phaseRepo.save(p2);

        addStep(p2, 1, "Build the WBS", "PM", "WBS document", "Gantt standard template", true);
        addStep(p2, 2, "Risk assessment", "PM", "Risk register", "Risk register", true);
        addStep(p2, 3, "Budget approval", "PM", "Approved budget", null, true);

        // Phase 3 : Execution
        PmoPhase p3 = new PmoPhase();
        p3.setOrganisation(org);
        p3.setDisplayOrder(3);
        p3.setName("Execution");
        p3.setColor("orange");
        p3.setPurpose("Deliver the project work.");
        p3.setGate("G3 · Ready to ship");
        phaseRepo.save(p3);

        addStep(p3, 1, "Monthly status report", "PM", "Status report", "Monthly project report", true);
        addStep(p3, 2, "Change request handling", "PM", "Change log", "Change request form", true);

        // Phase 4 : Monitoring
        PmoPhase p4 = new PmoPhase();
        p4.setOrganisation(org);
        p4.setDisplayOrder(4);
        p4.setName("Monitoring");
        p4.setColor("purple");
        p4.setPurpose("Track performance and quality.");
        p4.setGate("G4 · Customer acceptance");
        phaseRepo.save(p4);

        addStep(p4, 1, "FAT execution", "Quality", "FAT report", "FAT checklist", true);
        addStep(p4, 2, "Variance review", "PM", "Variance analysis", null, false);

        // Phase 5 : Closing
        PmoPhase p5 = new PmoPhase();
        p5.setOrganisation(org);
        p5.setDisplayOrder(5);
        p5.setName("Closing");
        p5.setColor("red");
        p5.setPurpose("Formally close the project.");
        p5.setGate("G5 · Project closed");
        phaseRepo.save(p5);

        addStep(p5, 1, "Lessons learned workshop", "PM", "Lessons learned doc", "Lessons learned workshop", true);
        addStep(p5, 2, "Final acceptance", "Sponsor", "Signed acceptance", null, true);

        System.out.println("✅ PMO phases seeded successfully");
    }

    private void addStep(PmoPhase phase, int order, String name, String responsible,
                         String deliverable, String template, boolean mandatory) {
        PmoStep step = new PmoStep();
        step.setPhase(phase);
        step.setDisplayOrder(order);
        step.setName(name);
        step.setResponsible(responsible);
        step.setDeliverable(deliverable);
        step.setTemplateName(template);
        step.setMandatory(mandatory);
        phase.getSteps().add(step);
    }
}