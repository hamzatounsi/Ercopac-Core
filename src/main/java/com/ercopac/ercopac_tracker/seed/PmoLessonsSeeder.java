package com.ercopac.ercopac_tracker.seed;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.pmo.domain.PmoLesson;
import com.ercopac.ercopac_tracker.pmo.repository.PmoLessonRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDate;

@Component
public class PmoLessonsSeeder implements CommandLineRunner {

    private final PmoLessonRepository lessonRepo;
    private final OrganisationRepository orgRepo;

    public PmoLessonsSeeder(PmoLessonRepository lessonRepo, OrganisationRepository orgRepo) {
        this.lessonRepo = lessonRepo;
        this.orgRepo = orgRepo;
    }

    @Override
    public void run(String... args) {
        if (lessonRepo.count() > 0) return;

        Organisation org = orgRepo.findAll().stream().findFirst().orElse(null);
        if (org == null) return;

        Object[][] data = {
            {"FAT punch list too long", LocalDate.of(2026, 7, 1), "To improve", "Quality", "Monitoring",
             "42 open points at FAT, 12 of them repeated from the last project.",
             "No check of previous punch lists.",
             "Review the last 3 punch lists at the design review.", "Quality", "Action defined"},
            {"Site not ready for installation", LocalDate.of(2026, 6, 2), "To improve", "Customer", "Monitoring",
             "Customer civil works were not finished at delivery.",
             "No formal site-readiness check before shipping.",
             "Add a site-readiness checklist 4 weeks before shipment.", "PM", "Open"},
            {"Overtime on site not budgeted", LocalDate.of(2026, 5, 8), "To improve", "Cost", "Execution",
             "Commissioning overtime added 6% to the site cost.",
             "Site plan assumed no weekend work.",
             "Budget 5% site contingency for overtime.", "Finance", "Open"},
            {"Long-lead items ordered too late", LocalDate.of(2026, 4, 20), "To improve", "Supplier", "Execution",
             "Gearboxes arrived 5 weeks late and pushed the FAT.",
             "PO released only after the full design freeze.",
             "Release long-lead POs at the preliminary design review.", "Procurement", "Action defined"},
            {"Early simulation saved 3 weeks", LocalDate.of(2026, 3, 15), "Went well", "Schedule", "Planning",
             "Virtual commissioning found PLC issues before site.",
             "Simulation standard on complex lines.",
             "Make simulation standard for lines above 3 machines.", "Engineering", "Closed"},
            {"Joint kick-off with the customer", LocalDate.of(2026, 2, 10), "Went well", "Team", "Initiation",
             "Shared kick-off aligned scope and contacts from day one.",
             "Standard process applied.",
             "Keep the joint kick-off in the standard process.", "PM", "Closed"}
        };

        for (Object[] row : data) {
            PmoLesson l = new PmoLesson();
            l.setOrganisation(org);
            l.setTitle((String) row[0]);
            l.setDate((LocalDate) row[1]);
            l.setType((String) row[2]);
            l.setCategory((String) row[3]);
            l.setPhase((String) row[4]);
            l.setWhatHappened((String) row[5]);
            l.setRootCause((String) row[6]);
            l.setRecommendation((String) row[7]);
            l.setOwner((String) row[8]);
            l.setStatus((String) row[9]);
            lessonRepo.save(l);
        }

        System.out.println("✅ PMO lessons seeded successfully (" + data.length + " lessons)");
    }
}