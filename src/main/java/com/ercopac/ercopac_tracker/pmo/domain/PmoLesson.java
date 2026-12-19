package com.ercopac.ercopac_tracker.pmo.domain;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "pmo_lessons")
public class PmoLesson {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organisation_id", nullable = false)
    @JsonIgnore
    private Organisation organisation;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(nullable = false)
    private LocalDate date;

    @Column(nullable = false, length = 20)
    private String type; // "Went well" ou "To improve"

    @Column(length = 50)
    private String category; // Quality, Customer, Cost, Supplier, Schedule, Team

    @Column(length = 50)
    private String phase; // Initiation, Planning, Execution, Monitoring, Closing

    @Column(length = 1000)
    private String whatHappened;

    @Column(length = 1000)
    private String rootCause;

    @Column(length = 1000)
    private String recommendation;

    @Column(length = 50)
    private String owner; // PM, Quality, Finance, Procurement, Engineering

    @Column(nullable = false, length = 20)
    private String status; // Open, Action defined, Closed

    // Getters/setters
    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Organisation getOrganisation() { return organisation; }
    public void setOrganisation(Organisation o) { this.organisation = o; }
    public String getTitle() { return title; }
    public void setTitle(String t) { this.title = t; }
    public LocalDate getDate() { return date; }
    public void setDate(LocalDate d) { this.date = d; }
    public String getType() { return type; }
    public void setType(String t) { this.type = t; }
    public String getCategory() { return category; }
    public void setCategory(String c) { this.category = c; }
    public String getPhase() { return phase; }
    public void setPhase(String p) { this.phase = p; }
    public String getWhatHappened() { return whatHappened; }
    public void setWhatHappened(String w) { this.whatHappened = w; }
    public String getRootCause() { return rootCause; }
    public void setRootCause(String r) { this.rootCause = r; }
    public String getRecommendation() { return recommendation; }
    public void setRecommendation(String r) { this.recommendation = r; }
    public String getOwner() { return owner; }
    public void setOwner(String o) { this.owner = o; }
    public String getStatus() { return status; }
    public void setStatus(String s) { this.status = s; }
}