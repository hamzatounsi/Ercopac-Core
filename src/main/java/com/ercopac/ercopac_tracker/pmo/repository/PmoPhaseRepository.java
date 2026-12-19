package com.ercopac.ercopac_tracker.pmo.repository;

import com.ercopac.ercopac_tracker.pmo.domain.PmoPhase;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PmoPhaseRepository extends JpaRepository<PmoPhase, Long> {
    List<PmoPhase> findByOrganisationIdOrderByDisplayOrderAsc(Long organisationId);
}