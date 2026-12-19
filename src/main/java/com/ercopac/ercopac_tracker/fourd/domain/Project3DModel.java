package com.ercopac.ercopac_tracker.fourd.domain;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * One uploaded CAD file version of a project. Every upload creates a new version; component
 * identifiers and task assignments are scoped to a version, so replacing a model can never leave
 * an assignment pointing at a component of another file.
 *
 * project_id and organisation_id are plain columns (no foreign key) so that the 4D module never
 * blocks deleting a project in the existing Projectum modules.
 */
@Entity
@Table(name = "project_3d_models",
        indexes = @Index(name = "idx_project_3d_models_project", columnList = "organisation_id, project_id"),
        uniqueConstraints = @UniqueConstraint(name = "uk_project_3d_models_version",
                columnNames = {"project_id", "version_number"}))
public class Project3DModel {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "organisation_id", nullable = false)
    private Long organisationId;

    @Column(name = "project_id", nullable = false)
    private Long projectId;

    @Column(name = "version_number", nullable = false)
    private Integer versionNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ModelStatus status;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Column(name = "original_file_name", nullable = false, length = 255)
    private String originalFileName;

    /** Server-generated relative path below the CAD storage root; never derived from user input. */
    @Column(name = "storage_path", nullable = false, length = 300)
    private String storagePath;

    @Enumerated(EnumType.STRING)
    @Column(name = "file_format", nullable = false, length = 10)
    private CadFileFormat fileFormat;

    @Column(name = "file_size", nullable = false)
    private Long fileSize;

    @Column(name = "sha256", nullable = false, length = 64)
    private String sha256;

    @Column(name = "component_count")
    private Integer componentCount;

    @Column(name = "length_unit", length = 20)
    private String lengthUnit;

    @Column(name = "uploaded_by_id")
    private Long uploadedById;

    @Column(name = "uploaded_by_name", length = 200)
    private String uploadedByName;

    @Column(name = "uploaded_at", nullable = false)
    private LocalDateTime uploadedAt;

    @Column(name = "processed_at")
    private LocalDateTime processedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getOrganisationId() { return organisationId; }
    public void setOrganisationId(Long organisationId) { this.organisationId = organisationId; }

    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }

    public Integer getVersionNumber() { return versionNumber; }
    public void setVersionNumber(Integer versionNumber) { this.versionNumber = versionNumber; }

    public ModelStatus getStatus() { return status; }
    public void setStatus(ModelStatus status) { this.status = status; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }

    public String getOriginalFileName() { return originalFileName; }
    public void setOriginalFileName(String originalFileName) { this.originalFileName = originalFileName; }

    public String getStoragePath() { return storagePath; }
    public void setStoragePath(String storagePath) { this.storagePath = storagePath; }

    public CadFileFormat getFileFormat() { return fileFormat; }
    public void setFileFormat(CadFileFormat fileFormat) { this.fileFormat = fileFormat; }

    public Long getFileSize() { return fileSize; }
    public void setFileSize(Long fileSize) { this.fileSize = fileSize; }

    public String getSha256() { return sha256; }
    public void setSha256(String sha256) { this.sha256 = sha256; }

    public Integer getComponentCount() { return componentCount; }
    public void setComponentCount(Integer componentCount) { this.componentCount = componentCount; }

    public String getLengthUnit() { return lengthUnit; }
    public void setLengthUnit(String lengthUnit) { this.lengthUnit = lengthUnit; }

    public Long getUploadedById() { return uploadedById; }
    public void setUploadedById(Long uploadedById) { this.uploadedById = uploadedById; }

    public String getUploadedByName() { return uploadedByName; }
    public void setUploadedByName(String uploadedByName) { this.uploadedByName = uploadedByName; }

    public LocalDateTime getUploadedAt() { return uploadedAt; }
    public void setUploadedAt(LocalDateTime uploadedAt) { this.uploadedAt = uploadedAt; }

    public LocalDateTime getProcessedAt() { return processedAt; }
    public void setProcessedAt(LocalDateTime processedAt) { this.processedAt = processedAt; }
}
