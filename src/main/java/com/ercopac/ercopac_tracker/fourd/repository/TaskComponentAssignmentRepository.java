package com.ercopac.ercopac_tracker.fourd.repository;

import com.ercopac.ercopac_tracker.fourd.domain.TaskComponentAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface TaskComponentAssignmentRepository extends JpaRepository<TaskComponentAssignment, Long> {

    @Query("select a from TaskComponentAssignment a join fetch a.component c "
            + "where a.model.id = :modelId and a.organisationId = :organisationId order by c.sortIndex")
    List<TaskComponentAssignment> findWithComponentByModel(@Param("modelId") Long modelId,
                                                           @Param("organisationId") Long organisationId);

    List<TaskComponentAssignment> findByModel_IdAndComponent_IdIn(Long modelId, Collection<Long> componentIds);

    @Modifying
    @Query("delete from TaskComponentAssignment a where a.model.id = :modelId")
    int deleteByModelId(@Param("modelId") Long modelId);
}
