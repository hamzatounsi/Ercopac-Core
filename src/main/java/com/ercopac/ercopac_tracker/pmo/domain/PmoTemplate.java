package com.ercopac.ercopac_tracker.pmo.domain;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;

@Entity
@Table(name = "pmo_templates")
public class PmoTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id", nullable = false)
    @JsonIgnore
    private Organisation organisation;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 50)
    private String category;

    @Column(length = 20)
    private String version;

    @Column(length = 50)
    private String owner;

    @Column(length = 50)
    private String phase;

    @Column(length = 1000)
    private String description;

    @Column(length = 500)
    private String link;

    @Column(nullable = false)
    private int usedInSteps = 0;

    @Column(nullable = false)
    private boolean active = true;

    // Getters/setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Organisation getOrganisation() { return organisation; }
    public void setOrganisation(Organisation o) { this.organisation = o; }
    public String getName() { return name; }
    public void setName(String n) { this.name = n; }
    public String getCategory() { return category; }
    public void setCategory(String c) { this.category = c; }
    public String getVersion() { return version; }
    public void setVersion(String v) { this.version = v; }
    public String getOwner() { return owner; }
    public void setOwner(String o) { this.owner = o; }
    public String getPhase() { return phase; }
    public void setPhase(String p) { this.phase = p; }
    public String getDescription() { return description; }
    public void setDescription(String d) { this.description = d; }
    public String getLink() { return link; }
    public void setLink(String l) { this.link = l; }
    public int getUsedInSteps() { return usedInSteps; }
    public void setUsedInSteps(int u) { this.usedInSteps = u; }
    public boolean isActive() { return active; }
    public void setActive(boolean a) { this.active = a; }
}