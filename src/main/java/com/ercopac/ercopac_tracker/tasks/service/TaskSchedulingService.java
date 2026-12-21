package com.ercopac.ercopac_tracker.tasks.service;

import com.ercopac.ercopac_tracker.planning.service.ProjectWorkingDayService;
import com.ercopac.ercopac_tracker.tasks.domain.ProjectTask;
import com.ercopac.ercopac_tracker.tasks.domain.TaskDependency;
import com.ercopac.ercopac_tracker.tasks.repository.ProjectTaskRepository;
import com.ercopac.ercopac_tracker.tasks.repository.TaskDependencyRepository;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Cascades date changes across task dependencies using a topological BFS.
 *
 * Two independent cascades run for each dependency edge:
 *  1. Baseline/Planned cascade — the working schedule. The successor SLIDES
 *     with the predecessor in both directions (earlier or later), not just
 *     pushed forward.
 *  2. Actual cascade — derived from the PREDECESSOR's actual dates, not
 *     baseline. Only runs if the predecessor actually has real progress
 *     recorded (actualStart/actualEnd set). Same bidirectional slide.
 *
 * After cascading, runs rollupSummaries so SUMMARY parents update.
 */
@Service
public class TaskSchedulingService {

    private final ProjectTaskRepository taskRepository;
    private final TaskDependencyRepository dependencyRepository;

    // @Lazy breaks the circular dependency with ProjectTaskService
    private final ProjectTaskService projectTaskService;
    private final com.ercopac.ercopac_tracker.planning.service.ProjectWorkingDayService workingDayService;




public TaskSchedulingService(
        ProjectTaskRepository taskRepository,
        TaskDependencyRepository dependencyRepository,
        @Lazy ProjectTaskService projectTaskService,
        ProjectWorkingDayService workingDayService
) {
    this.taskRepository = taskRepository;
    this.dependencyRepository = dependencyRepository;
    this.projectTaskService = projectTaskService;
    this.workingDayService = workingDayService;
}

/** Counts working days with the successor's own calendar (project default if none). */
private LocalDate addDays(ProjectTask task, LocalDate date, int days) {
    return workingDayService.addWorkingDays(task.getProjectId(), task.getOrganisationId(),
            task.getCalendarId(), date, days);
}

private int spanDays(ProjectTask task, LocalDate start, LocalDate end) {
    return workingDayService.workingDuration(task.getProjectId(), task.getOrganisationId(),
            task.getCalendarId(), start, end);
}
    /**
     * Starting from the given task, cascade date changes to all successors
     * using a topological BFS. Respects FS, SS, FF, SF dependency types
     * with lag. After cascading, runs rollupSummaries so SUMMARY parents update.
     */
    public void rescheduleFromTask(Long projectId, Long startTaskId) {
        List<ProjectTask> allTasks = taskRepository
                .findByProjectIdOrderByDisplayOrderAscIdAsc(projectId);

        if (allTasks.isEmpty()) return;

        List<TaskDependency> allDeps = dependencyRepository.findByProjectId(projectId);

        // Build successor map: predecessorId → list of dependencies where it is predecessor
        Map<Long, List<TaskDependency>> successorMap = allDeps.stream()
                .collect(Collectors.groupingBy(TaskDependency::getPredecessorTaskId));

        // BFS from the changed task
        Set<Long> visited = new HashSet<>();
        Queue<Long> queue = new LinkedList<>();
        queue.add(startTaskId);

        while (!queue.isEmpty()) {
            Long currentId = queue.poll();
            if (visited.contains(currentId)) continue;
            visited.add(currentId);

            List<TaskDependency> outgoing = successorMap.getOrDefault(currentId, List.of());

            for (TaskDependency dep : outgoing) {
                Long successorId = dep.getSuccessorTaskId();
                ProjectTask successor = allTasks.stream()
                        .filter(t -> t.getId().equals(successorId))
                        .findFirst()
                        .orElse(null);

                if (successor == null) continue;

                // Skip manually-scheduled tasks
                if ("MANUAL".equalsIgnoreCase(successor.getScheduleMode())) continue;
                // Tasks without any dates (e.g. imported without dates) are not scheduled
                if (successor.getBaselineStart() == null && successor.getBaselineEnd() == null
                        && successor.getPlannedStart() == null && successor.getPlannedEnd() == null
                        && successor.getActualStart() == null && successor.getActualEnd() == null) continue;

                ProjectTask predecessor = allTasks.stream()
                        .filter(t -> t.getId().equals(currentId))
                        .findFirst()
                        .orElse(null);

                if (predecessor == null) continue;

                boolean plannedChanged = applyDependency(predecessor, successor, dep);
                boolean actualChanged = applyActualDependency(predecessor, successor, dep);

                if (plannedChanged || actualChanged) {
                    taskRepository.save(successor);
                    queue.add(successorId);
                }
            }
        }

        // FIX: after cascading, rollup summaries so parent dates update
        projectTaskService.rollupSummariesPublic(projectId);
    }

    /**
     * Apply a single dependency constraint to baseline/planned dates and
     * return true if successor dates changed.
     *
     * FIX: the successor now SLIDES with the predecessor in both directions
     * (earlier or later), instead of only ever being pushed forward.
     * Note: with multiple predecessors on the same successor, whichever
     * dependency edge is processed last in the BFS will win — this keeps
     * the behavior simple and correct for the common single-predecessor
     * chain case.
     */
    private boolean applyDependency(ProjectTask pred, ProjectTask succ, TaskDependency dep) {
        LocalDate predStart = pred.getBaselineStart() != null ? pred.getBaselineStart() : pred.getPlannedStart();
        LocalDate predEndRaw = pred.getBaselineEnd() != null ? pred.getBaselineEnd() : pred.getPlannedEnd();
        if (predStart == null && predEndRaw == null) return false;
        LocalDate predEnd = predEndRaw != null ? predEndRaw : predStart;
        if (predStart == null) predStart = predEnd;

        String type = dep.getDependencyType() == null ? "FS" : dep.getDependencyType().toUpperCase();
        int lag = dep.getLagDays() == null ? 0 : dep.getLagDays();

        LocalDate currentStart = succ.getBaselineStart() != null ? succ.getBaselineStart() : succ.getPlannedStart();
        LocalDate currentEnd   = succ.getBaselineEnd() != null ? succ.getBaselineEnd() : succ.getPlannedEnd();

        boolean isMilestone = "MILESTONE".equalsIgnoreCase(succ.getTaskType());
        int duration = isMilestone ? 0 : (succ.getDurationDays() != null ? Math.max(1, succ.getDurationDays()) : 1);

        LocalDate requiredStart = null;
        LocalDate requiredEnd = null;
        switch (type) {
            case "SS": requiredStart = addDays(succ, predStart, lag); break;
            case "FF": requiredEnd = addDays(succ, predEnd, lag); break;
            case "SF": requiredEnd = addDays(succ, predStart, lag); break;
            default:   requiredStart = addDays(succ, predEnd, 1 + lag); // FS
        }

        LocalDate computedStart = currentStart;
        LocalDate computedEnd = currentEnd;
        if (requiredStart != null) {
            computedStart = requiredStart;
            computedEnd = isMilestone ? computedStart : addDays(succ, computedStart, duration - 1);
        } else if (requiredEnd != null) {
            computedEnd = requiredEnd;
            computedStart = isMilestone ? computedEnd : addDays(succ, computedEnd, -(duration - 1));
        }

        boolean changed = !Objects.equals(computedStart, currentStart) || !Objects.equals(computedEnd, currentEnd);
        if (changed) {
            succ.setBaselineStart(computedStart);
            succ.setBaselineEnd(computedEnd);
            succ.setPlannedStart(computedStart);
            succ.setPlannedEnd(computedEnd);
            // The cascade keeps the task's duration; it only slides the dates.
            if (!isMilestone && succ.getDurationDays() == null) succ.setDurationDays(duration);
        }
        return changed;
    }

    private boolean applyActualDependency(ProjectTask pred, ProjectTask succ, TaskDependency dep) {
        if (pred.getActualStart() == null && pred.getActualEnd() == null) return false;

        String type = dep.getDependencyType() == null ? "FS" : dep.getDependencyType().toUpperCase();
        int lag = dep.getLagDays() == null ? 0 : dep.getLagDays();

        LocalDate predActualStart = pred.getActualStart();
        LocalDate predActualEnd = pred.getActualEnd() != null ? pred.getActualEnd() : pred.getActualStart();
        LocalDate currentStart = succ.getActualStart();
        LocalDate currentEnd = succ.getActualEnd();

        boolean isMilestone = "MILESTONE".equalsIgnoreCase(succ.getTaskType());
        int duration;
        if (isMilestone) {
            duration = 0;
        } else if (currentStart != null && currentEnd != null) {
            duration = spanDays(succ, currentStart, currentEnd);
        } else {
            duration = succ.getDurationDays() != null ? Math.max(1, succ.getDurationDays()) : 1;
        }

        LocalDate requiredStart = null;
        LocalDate requiredEnd = null;
        switch (type) {
            case "SS": if (predActualStart != null) requiredStart = addDays(succ, predActualStart, lag); break;
            case "FF": if (predActualEnd != null) requiredEnd = addDays(succ, predActualEnd, lag); break;
            case "SF": if (predActualStart != null) requiredEnd = addDays(succ, predActualStart, lag); break;
            default:   if (predActualEnd != null) requiredStart = addDays(succ, predActualEnd, 1 + lag); // FS
        }
        if (requiredStart == null && requiredEnd == null) return false;

        LocalDate computedStart = currentStart;
        LocalDate computedEnd = currentEnd;
        if (requiredStart != null) {
            computedStart = requiredStart;
            computedEnd = isMilestone ? computedStart : addDays(succ, computedStart, duration - 1);
        } else {
            computedEnd = requiredEnd;
            computedStart = isMilestone ? computedEnd : addDays(succ, computedEnd, -(duration - 1));
        }

        boolean changed = !Objects.equals(computedStart, currentStart) || !Objects.equals(computedEnd, currentEnd);
        if (changed) {
            succ.setActualStart(computedStart);
            succ.setActualEnd(computedEnd);
        }
        return changed;
    }
}