package com.ercopac.ercopac_tracker.fourd.domain;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * Links a component of a model version to an existing Gantt task (project_tasks stays the only
 * schedule). A component has at most one installation task; an assignment on an assembly applies
 * to every descendant without an assignment of its own.
 *
 * task_id is a plain column (no foreign key) so that deleting a task in the Gantt is never blocked;
 * assignments of deleted tasks are dropped when the 4D module reads them.
 */
@Entity
@Table(name = "task_component_assignments",
        indexes = {
                @Index(name = "idx_task_component_assignments_model", columnList = "model_id"),
                @Index(name = "idx_task_component_assignments_task", columnList = "task_id")
        },
        uniqueConstraints = @UniqueConstraint(name = "uk_task_component_assignments_component",
                columnNames = {"model_id", "component_id"}))
public class TaskComponentAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organisation_id", nullable = false)
    private Long organisationId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "model_id", nullable = false)
    private Project3DModel model;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "component_id", nullable = false)
    private ModelComponent component;

    @Column(name = "task_id", nullable = false)
    private Long taskId;

    @Column(name = "assigned_by_id")
    private Long assignedById;

    @Column(name = "assigned_at", nullable = false)
    private LocalDateTime assignedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getOrganisationId() { return organisationId; }
    public void setOrganisationId(Long organisationId) { this.organisationId = organisationId; }

    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }

    public Project3DModel getModel() { return model; }
    public void setModel(Project3DModel model) { this.model = model; }

    public ModelComponent getComponent() { return component; }
    public void setComponent(ModelComponent component) { this.component = component; }

    public Long getTaskId() { return taskId; }
    public void setTaskId(Long taskId) { this.taskId = taskId; }

    public Long getAssignedById() { return assignedById; }
    public void setAssignedById(Long assignedById) { this.assignedById = assignedById; }

    public LocalDateTime getAssignedAt() { return assignedAt; }
    public void setAssignedAt(LocalDateTime assignedAt) { this.assignedAt = assignedAt; }
}
