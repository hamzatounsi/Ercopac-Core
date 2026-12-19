package com.ercopac.ercopac_tracker.pmo.repository;

import com.ercopac.ercopac_tracker.pmo.domain.PmoLesson;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;

public interface PmoLessonRepository extends JpaRepository<PmoLesson, Long> {
    List<PmoLesson> findByOrganisationIdOrderByDateDesc(Long organisationId);
}