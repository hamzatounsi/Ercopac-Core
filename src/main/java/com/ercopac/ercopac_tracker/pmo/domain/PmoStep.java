package com.ercopac.ercopac_tracker.pmo.domain;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

@Entity
@Table(name = "pmo_steps")
public class PmoStep {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "phase_id", nullable = false)
    @JsonIgnore
    private PmoPhase phase;

    @Column(nullable = false)
    private int displayOrder;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 50)
    private String responsible;

    @Column(length = 300)
    private String deliverable;

    @Column(length = 200)
    private String templateName;

    @Column(nullable = false)
    private boolean mandatory;

    // Getters/setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public PmoPhase getPhase() { return phase; }
    public void setPhase(PmoPhase p) { this.phase = p; }
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int d) { this.displayOrder = d; }
    public String getName() { return name; }
    public void setName(String n) { this.name = n; }
    public String getResponsible() { return responsible; }
    public void setResponsible(String r) { this.responsible = r; }
    public String getDeliverable() { return deliverable; }
    public void setDeliverable(String d) { this.deliverable = d; }
    public String getTemplateName() { return templateName; }
    public void setTemplateName(String t) { this.templateName = t; }
    public boolean isMandatory() { return mandatory; }
    public void setMandatory(boolean m) { this.mandatory = m; }
}