package com.ercopac.ercopac_tracker.fourd.repository;

import com.ercopac.ercopac_tracker.fourd.domain.ModelComponent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface ModelComponentRepository extends JpaRepository<ModelComponent, Long> {

    List<ModelComponent> findByModel_IdAndComponentKeyIn(Long modelId, Collection<String> componentKeys);

    /** [id, namePath] of every component of a model version. */
    @Query("select c.id, c.namePath from ModelComponent c where c.model.id = :modelId")
    List<Object[]> findIdAndNamePathByModelId(@Param("modelId") Long modelId);

    long countByModel_Id(Long modelId);

    @Modifying
    @Query("delete from ModelComponent c where c.model.id = :modelId")
    int deleteByModelId(@Param("modelId") Long modelId);
}
