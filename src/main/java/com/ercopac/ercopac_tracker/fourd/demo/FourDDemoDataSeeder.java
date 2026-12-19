package com.ercopac.ercopac_tracker.fourd.demo;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.projects.domain.Project;
import com.ercopac.ercopac_tracker.projects.repository.ProjectRepository;
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.repository.ProjectTaskRepository;
import com.ercopac.ercopac_tracker.user.AppUser;
import com.ercopac.ercopac_tracker.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;

/**
 * Synthetic 4D Planning demonstration project for the isolated demo environment only: an
 * intralogistics sorter installation whose WBS mirrors the main assemblies of the reference CAD
 * model, so components can be linked to tasks during a presentation. Runs after the staging demo
 * seeder (ApplicationReadyEvent) and reuses its fictional organisation and accounts. Idempotent.
 */
@Component
@Profile("demo & !production & !prod")
@ConditionalOnProperty(name = "app.four-d-demo-seed.enabled", havingValue = "true")
public class FourDDemoDataSeeder {

    static final String PROJECT_CODE = "DEMO-4D-001";
    private static final String ORGANISATION_CODE = "STAGING_DEMO";
    private static final String PROJECT_MANAGER_EMAIL = "project.manager@projectum.example";

    private static final Logger log = LoggerFactory.getLogger(FourDDemoDataSeeder.class);

    /** wbs, name, start week, duration in weeks (0 = summary, dates from children). */
    private static final Object[][] WBS = {
            {"1", "Building shell", 0, 0},
            {"1.1", "Ground slab (bays 1-6)", 0, 4},
            {"1.2", "Walls and dock openings", 3, 5},
            {"1.3", "Roof (bays 1-6)", 6, 4},
            {"1.4", "Floor markings", 20, 2},
            {"2", "Mezzanine and flooring", 0, 0},
            {"2.1", "Mezzanine steel - west", 8, 3},
            {"2.2", "Mezzanine steel - east", 10, 3},
            {"2.3", "Decks, stairs and pallet gates", 12, 4},
            {"3", "Conveyors", 0, 0},
            {"3.1", "Put-wall lines - north", 14, 3},
            {"3.2", "Put-wall lines - south", 15, 3},
            {"3.3", "Pack-station grid", 16, 4},
            {"4", "Sorting system", 0, 0},
            {"4.1", "Sorter platform and track", 13, 3},
            {"4.2", "Carriers and cross-belts", 16, 2},
            {"4.3", "Induct inclines and scan tunnel", 17, 2},
            {"4.4", "West leg lines", 17, 3},
            {"4.5", "Dock lines (middle)", 18, 4},
            {"4.6", "Outfeed lines (east)", 19, 3},
            {"5", "Fire safety", 0, 0},
            {"5.1", "Sprinkler mains and valve station", 11, 2},
            {"5.2", "Roof sprinkler lines", 12, 4},
            {"5.3", "Under-platform sprinkler lines", 17, 3},
            {"6", "Electrical and commissioning", 0, 0},
            {"6.1", "Cable trays", 15, 4},
            {"6.2", "Control panels", 19, 2},
            {"6.3", "Commissioning and handover", 22, 2},
    };

    private final OrganisationRepository organisationRepository;
    private final ProjectRepository projectRepository;
    private final ProjectTaskRepository taskRepository;
    private final UserRepository userRepository;

    public FourDDemoDataSeeder(OrganisationRepository organisationRepository, ProjectRepository projectRepository,
                               ProjectTaskRepository taskRepository, UserRepository userRepository) {
        this.organisationRepository = organisationRepository;
        this.projectRepository = projectRepository;
        this.taskRepository = taskRepository;
        this.userRepository = userRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void seed() {
        Organisation organisation = organisationRepository.findByCode(ORGANISATION_CODE).orElse(null);
        if (organisation == null) {
            log.warn("4D demo seed skipped: organisation {} not found (enable APP_STAGING_SEED_ENABLED first).", ORGANISATION_CODE);
            return;
        }
        if (projectRepository.findByCode(PROJECT_CODE).isPresent()) {
            Project existing = projectRepository.findByCode(PROJECT_CODE).get();
            if (!organisation.getId().equals(existing.getOrganisation().getId())) {
                throw new IllegalStateException("Demo project code " + PROJECT_CODE + " belongs to another organisation.");
            }
            return;
        }
        AppUser manager = userRepository.findByEmailIgnoreCase(PROJECT_MANAGER_EMAIL).orElse(null);
        LocalDate start = LocalDate.now().minusWeeks(9).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate end = start.plusWeeks(24);

        Project project = new Project();
        project.setCode(PROJECT_CODE);
        project.setName("Intralogistics Sorter Installation (fictional)");
        project.setShortName("4D");
        project.setOrganisation(organisation);
        project.setPortfolio("Demonstrations");
        project.setOrgAssignment("Intralogistics");
        project.setCountry("Germany");
        project.setProjectType("Customer Delivery");
        project.setProjectPhase("EXECUTION");
        project.setPriority("HIGH");
        project.setRiskLevel("MEDIUM");
        project.setCustomer("Example Logistics GmbH");
        project.setPlannedStart(start);
        project.setPlannedEnd(end);
        project.setProgress(35);
        project.setProjectBudget(new BigDecimal("4200000"));
        project.setTotalProjectBudget(new BigDecimal("4200000"));
        project.setEstimatedCost(new BigDecimal("3150000"));
        if (manager != null) {
            project.setProjectManagerId(manager.getId());
            project.setProjectManagerName(manager.getFullName());
        }
        project.setComment("Fictional demonstration data for the 4D Planning module.");
        project = projectRepository.save(project);

        LocalDate today = LocalDate.now();
        ProjectTask summary = null;
        LocalDate summaryStart = null;
        LocalDate summaryEnd = null;
        int order = 1;
        for (Object[] row : WBS) {
            String wbs = (String) row[0];
            int week = (Integer) row[2];
            int weeks = (Integer) row[3];
            boolean isSummary = weeks == 0;
            if (isSummary && summary != null) closeSummary(summary, summaryStart, summaryEnd, today);

            ProjectTask task = new ProjectTask();
            task.setProjectId(project.getId());
            task.setOrganisationId(organisation.getId());
            task.setWbsCode(wbs);
            task.setName((String) row[1]);
            task.setDescription("Fictional 4D demonstration task.");
            task.setDisplayOrder(order++);
            task.setTaskType(isSummary ? "SUMMARY" : "TASK");
            task.setOutlineLevel(isSummary ? 0 : 1);
            task.setParentId(isSummary ? null : summary.getId());
            task.setActive(true);
            task.setAllocationPercent(100);
            task.setAssignedUser(manager);
            if (!isSummary) {
                LocalDate s = start.plusWeeks(week);
                LocalDate e = s.plusWeeks(weeks).minusDays(3); // Monday .. Friday
                schedule(task, s, e, today);
                task.setPlannedHours(new BigDecimal(weeks * 160));
                summaryStart = summaryStart == null || s.isBefore(summaryStart) ? s : summaryStart;
                summaryEnd = summaryEnd == null || e.isAfter(summaryEnd) ? e : summaryEnd;
            } else {
                summaryStart = null;
                summaryEnd = null;
            }
            task = taskRepository.save(task);
            if (isSummary) summary = task;
        }
        if (summary != null) closeSummary(summary, summaryStart, summaryEnd, today);
        log.info("4D demo project {} created with {} WBS rows.", PROJECT_CODE, WBS.length);
    }

    private void closeSummary(ProjectTask summary, LocalDate start, LocalDate end, LocalDate today) {
        if (start == null || end == null) return;
        schedule(summary, start, end, today);
        taskRepository.save(summary);
    }

    /** Planned = baseline; synthetic recorded progress follows the plan up to today. */
    private static void schedule(ProjectTask task, LocalDate start, LocalDate end, LocalDate today) {
        task.setPlannedStart(start);
        task.setPlannedEnd(end);
        task.setBaselineStart(start);
        task.setBaselineEnd(end);
        int days = (int) (end.toEpochDay() - start.toEpochDay()) + 1;
        task.setDurationDays(days);
        int pct = today.isBefore(start) ? 0 : today.isAfter(end) ? 100
                : (int) Math.round(100.0 * (today.toEpochDay() - start.toEpochDay()) / days);
        task.setPercentComplete(pct);
        task.setStatus(pct >= 100 ? "COMPLETED" : pct > 0 ? "IN_PROGRESS" : "NOT_STARTED");
        if (pct > 0) task.setActualStart(start);
        if (pct >= 100) task.setActualEnd(end);
    }
}
