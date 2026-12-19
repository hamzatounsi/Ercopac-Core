package com.ercopac.ercopac_tracker.fourd.domain;

import jakarta.persistence.*;

/**
 * One node (assembly or part occurrence) of a model version's assembly tree.
 *
 * component_key is the stable identifier of the occurrence inside the uploaded file version (for
 * STEP: the chain of NEXT_ASSEMBLY_USAGE_OCCURRENCE entity ids from the root), so components with
 * duplicate names stay distinct. name_path ("Conveyors#1/Line A#2/...") is only used to carry
 * assignments over to a newer version of the model.
 *
 * Rows are written in bulk with JDBC (see ModelComponentBulkWriter); the mapping is used for reads.
 */
@Entity
@Table(name = "model_components",
        indexes = @Index(name = "idx_model_components_model", columnList = "model_id, sort_index"),
        uniqueConstraints = @UniqueConstraint(name = "uk_model_components_key",
                columnNames = {"model_id", "component_key"}))
public class ModelComponent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "model_id", nullable = false)
    private Project3DModel model;

    @Column(name = "organisation_id", nullable = false)
    private Long organisationId;

    @Column(name = "component_key", nullable = false, length = 512)
    private String componentKey;

    @Column(name = "parent_key", length = 512)
    private String parentKey;

    @Column(name = "name", nullable = false, length = 300)
    private String name;

    @Column(name = "name_path", nullable = false, length = 4000)
    private String namePath;

    @Column(name = "depth", nullable = false)
    private Integer depth;

    @Column(name = "sort_index", nullable = false)
    private Integer sortIndex;

    @Column(name = "has_geometry", nullable = false)
    private boolean hasGeometry;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Project3DModel getModel() { return model; }
    public void setModel(Project3DModel model) { this.model = model; }

    public Long getOrganisationId() { return organisationId; }
    public void setOrganisationId(Long organisationId) { this.organisationId = organisationId; }

    public String getComponentKey() { return componentKey; }
    public void setComponentKey(String componentKey) { this.componentKey = componentKey; }

    public String getParentKey() { return parentKey; }
    public void setParentKey(String parentKey) { this.parentKey = parentKey; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getNamePath() { return namePath; }
    public void setNamePath(String namePath) { this.namePath = namePath; }

    public Integer getDepth() { return depth; }
    public void setDepth(Integer depth) { this.depth = depth; }

    public Integer getSortIndex() { return sortIndex; }
    public void setSortIndex(Integer sortIndex) { this.sortIndex = sortIndex; }

    public boolean isHasGeometry() { return hasGeometry; }
    public void setHasGeometry(boolean hasGeometry) { this.hasGeometry = hasGeometry; }
}
