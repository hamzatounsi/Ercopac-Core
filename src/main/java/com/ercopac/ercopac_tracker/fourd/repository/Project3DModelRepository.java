package com.ercopac.ercopac_tracker.fourd.repository;

import com.ercopac.ercopac_tracker.fourd.domain.ModelStatus;
import com.ercopac.ercopac_tracker.fourd.domain.Project3DModel;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface Project3DModelRepository extends JpaRepository<Project3DModel, Long> {

    List<Project3DModel> findByProjectIdAndOrganisationIdOrderByVersionNumberDesc(Long projectId, Long organisationId);

    Optional<Project3DModel> findByIdAndProjectIdAndOrganisationId(Long id, Long projectId, Long organisationId);

    List<Project3DModel> findByProjectIdAndOrganisationIdAndActiveTrue(Long projectId, Long organisationId);

    Optional<Project3DModel> findFirstByProjectIdAndOrganisationIdAndStatusOrderByVersionNumberDesc(
            Long projectId, Long organisationId, ModelStatus status);

    @Query("select coalesce(max(m.versionNumber), 0) from Project3DModel m where m.projectId = :projectId")
    int findMaxVersionNumber(@Param("projectId") Long projectId);
}
