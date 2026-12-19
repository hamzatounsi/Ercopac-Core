package com.ercopac.ercopac_tracker.pmo.web;

import com.ercopac.ercopac_tracker.organisation.domain.Organisation;
import com.ercopac.ercopac_tracker.organisation.repository.OrganisationRepository;
import com.ercopac.ercopac_tracker.pmo.domain.PmoPhase;
import com.ercopac.ercopac_tracker.pmo.domain.PmoTemplate;
import com.ercopac.ercopac_tracker.pmo.repository.PmoPhaseRepository;
import com.ercopac.ercopac_tracker.pmo.repository.PmoTemplateRepository;
import com.ercopac.ercopac_tracker.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.ercopac.ercopac_tracker.pmo.domain.PmoLesson;
import com.ercopac.ercopac_tracker.pmo.repository.PmoLessonRepository;
import java.util.List;

@RestController
@RequestMapping("/api/pmo")
public class PmoController {

    private final PmoPhaseRepository phaseRepo;
    private final PmoTemplateRepository templateRepo;  // ✅ AJOUTÉ
    private final OrganisationRepository orgRepo;
    private final SecurityUtils securityUtils;
    private final PmoLessonRepository lessonRepo;
    public PmoController(
            PmoPhaseRepository phaseRepo,
            PmoTemplateRepository templateRepo, 
            PmoLessonRepository lessonRepo,// ✅ AJOUTÉ
            OrganisationRepository orgRepo,
            SecurityUtils securityUtils
    ) {
        this.phaseRepo = phaseRepo;
        this.templateRepo = templateRepo; 
        this.lessonRepo = lessonRepo;// ✅ AJOUTÉ
        this.orgRepo = orgRepo;
        this.securityUtils = securityUtils;
    }

    // ==================== PHASES ====================

    @GetMapping("/phases")
    public ResponseEntity<List<PmoPhase>> getPhases() {
        Long orgId = securityUtils.getCurrentOrganisationId();
        return ResponseEntity.ok(phaseRepo.findByOrganisationIdOrderByDisplayOrderAsc(orgId));
    }

    @PostMapping("/phases")
    public ResponseEntity<PmoPhase> createPhase(@RequestBody PmoPhase phase) {
        Long orgId = securityUtils.getCurrentOrganisationId();
        Organisation org = orgRepo.findById(orgId).orElseThrow();
        phase.setOrganisation(org);
        if (phase.getDisplayOrder() == 0) {
            phase.setDisplayOrder(phaseRepo.findByOrganisationIdOrderByDisplayOrderAsc(orgId).size() + 1);
        }
        if (phase.getSteps() != null) {
            phase.getSteps().forEach(s -> s.setPhase(phase));
        }
        return ResponseEntity.ok(phaseRepo.save(phase));
    }

    @PutMapping("/phases/{id}")
    public ResponseEntity<PmoPhase> updatePhase(@PathVariable Long id, @RequestBody PmoPhase phase) {
        PmoPhase existing = phaseRepo.findById(id).orElseThrow();
        existing.setName(phase.getName());
        existing.setGate(phase.getGate());
        existing.setColor(phase.getColor());
        existing.setPurpose(phase.getPurpose());
        if (phase.getSteps() != null) {
            phase.getSteps().forEach(s -> s.setPhase(existing));
            existing.setSteps(phase.getSteps());
        }
        return ResponseEntity.ok(phaseRepo.save(existing));
    }

    @DeleteMapping("/phases/{id}")
    public ResponseEntity<Void> deletePhase(@PathVariable Long id) {
        phaseRepo.deleteById(id);
        return ResponseEntity.ok().build();
    }

    // ==================== TEMPLATES ====================

    @GetMapping("/templates")
    public ResponseEntity<List<PmoTemplate>> getTemplates() {
        Long orgId = securityUtils.getCurrentOrganisationId();
        return ResponseEntity.ok(templateRepo.findByOrganisationIdAndActiveTrueOrderByCategoryAscNameAsc(orgId));
    }

    @PostMapping("/templates")
    public ResponseEntity<PmoTemplate> createTemplate(@RequestBody PmoTemplate template) {
        Long orgId = securityUtils.getCurrentOrganisationId();
        Organisation org = orgRepo.findById(orgId).orElseThrow();
        template.setOrganisation(org);
        template.setActive(true);
        if (template.getVersion() == null) template.setVersion("v1.0");
        return ResponseEntity.ok(templateRepo.save(template));
    }

    @PutMapping("/templates/{id}")
    public ResponseEntity<PmoTemplate> updateTemplate(@PathVariable Long id, @RequestBody PmoTemplate template) {
        PmoTemplate existing = templateRepo.findById(id).orElseThrow();
        existing.setName(template.getName());
        existing.setCategory(template.getCategory());
        existing.setVersion(template.getVersion());
        existing.setOwner(template.getOwner());
        existing.setPhase(template.getPhase());
        existing.setDescription(template.getDescription());
        existing.setLink(template.getLink());
        return ResponseEntity.ok(templateRepo.save(existing));
    }

    @DeleteMapping("/templates/{id}")
    public ResponseEntity<Void> deleteTemplate(@PathVariable Long id) {
        PmoTemplate t = templateRepo.findById(id).orElseThrow();
        t.setActive(false);  // Soft delete
        templateRepo.save(t);
        return ResponseEntity.ok().build();
    }
    //==================== LESSONS ====================

    		@GetMapping("/lessons")
    		public ResponseEntity<List<PmoLesson>> getLessons() {
    		    Long orgId = securityUtils.getCurrentOrganisationId();
    		    return ResponseEntity.ok(lessonRepo.findByOrganisationIdOrderByDateDesc(orgId));
    		}

    		@PostMapping("/lessons")
    		public ResponseEntity<PmoLesson> createLesson(@RequestBody PmoLesson lesson) {
    		    Long orgId = securityUtils.getCurrentOrganisationId();
    		    Organisation org = orgRepo.findById(orgId).orElseThrow();
    		    lesson.setOrganisation(org);
    		    if (lesson.getStatus() == null) lesson.setStatus("Open");
    		    return ResponseEntity.ok(lessonRepo.save(lesson));
    		}

    		@PutMapping("/lessons/{id}")
    		public ResponseEntity<PmoLesson> updateLesson(@PathVariable Long id, @RequestBody PmoLesson lesson) {
    		    PmoLesson existing = lessonRepo.findById(id).orElseThrow();
    		    existing.setTitle(lesson.getTitle());
    		    existing.setDate(lesson.getDate());
    		    existing.setType(lesson.getType());
    		    existing.setCategory(lesson.getCategory());
    		    existing.setPhase(lesson.getPhase());
    		    existing.setWhatHappened(lesson.getWhatHappened());
    		    existing.setRootCause(lesson.getRootCause());
    		    existing.setRecommendation(lesson.getRecommendation());
    		    existing.setOwner(lesson.getOwner());
    		    existing.setStatus(lesson.getStatus());
    		    return ResponseEntity.ok(lessonRepo.save(existing));
    		}

    		@DeleteMapping("/lessons/{id}")
    		public ResponseEntity<Void> deleteLesson(@PathVariable Long id) {
    		    lessonRepo.deleteById(id);
    		    return ResponseEntity.ok().build();
    		}
}