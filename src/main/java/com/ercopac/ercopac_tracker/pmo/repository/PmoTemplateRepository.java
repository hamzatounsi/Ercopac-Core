package com.ercopac.ercopac_tracker.pmo.repository;

import com.ercopac.ercopac_tracker.pmo.domain.PmoTemplate;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PmoTemplateRepository extends JpaRepository<PmoTemplate, Long> {
    List<PmoTemplate> findByOrganisationIdAndActiveTrueOrderByCategoryAscNameAsc(Long organisationId);
}