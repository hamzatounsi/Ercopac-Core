package com.ercopac.ercopac_tracker.pmo.domain;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "pmo_phases")
public class PmoPhase {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id", nullable = false)
    @JsonIgnore
    private Organisation organisation;

    @Column(nullable = false)
    private int displayOrder;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 200)
    private String gate;

    @Column(length = 20)
    private String color;

    @Column(length = 500)
    private String purpose;

    @OneToMany(mappedBy = "phase", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("displayOrder ASC")
    private List<PmoStep> steps = new ArrayList<>();

    // Getters/setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Organisation getOrganisation() { return organisation; }
    public void setOrganisation(Organisation o) { this.organisation = o; }
    public int getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(int d) { this.displayOrder = d; }
    public String getName() { return name; }
    public void setName(String n) { this.name = n; }
    public String getGate() { return gate; }
    public void setGate(String g) { this.gate = g; }
    public String getColor() { return color; }
    public void setColor(String c) { this.color = c; }
    public String getPurpose() { return purpose; }
    public void setPurpose(String p) { this.purpose = p; }
    public List<PmoStep> getSteps() { return steps; }
    public void setSteps(List<PmoStep> s) { this.steps = s; }
}