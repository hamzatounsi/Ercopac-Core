package com.ercopac.ercopac_tracker.fourd.web;

import com.ercopac.ercopac_tracker.fourd.domain.CadFileFormat;
import com.ercopac.ercopac_tracker.fourd.dto.FourDDtos.*;
import com.ercopac.ercopac_tracker.fourd.service.FourDPlanningService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 4D Planning API. The URL rules of SecurityConfig limit /api/projects/** and /api/four-d/** to
 * the manager roles; every project endpoint additionally checks the PLANNING permission here and the
 * feature switch, organisation and project access in FourDPlanningService.
 */
@RestController
public class FourDPlanningController {

    private static final String PLANNING_READ =
            "@permissionChecker.canRead(authentication, T(com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule).PLANNING)";

    private static final String PLANNING_WRITE =
            "@permissionChecker.canWrite(authentication, T(com.ercopac.ercopac_tracker.platform_permissions.domain.PermissionModule).PLANNING)";

    private static final String BASE = "/api/projects/{projectId}/four-d";

    private final FourDPlanningService service;

    public FourDPlanningController(FourDPlanningService service) {
        this.service = service;
    }

    /** Whether the module is switched on; answered even when it is off so the UI can hide it. */
    @GetMapping("/api/four-d/config")
    @PreAuthorize("isAuthenticated()")
    public FourDConfigDto config() {
        return service.config();
    }

    @GetMapping(BASE + "/models")
    @PreAuthorize(PLANNING_READ)
    public List<ModelDto> listModels(@PathVariable Long projectId) {
        return service.listModels(projectId);
    }

    @PostMapping(value = BASE + "/models", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(PLANNING_WRITE)
    public ModelDto upload(@PathVariable Long projectId, @RequestParam("file") MultipartFile file) {
        return service.upload(projectId, file);
    }

    @PutMapping(BASE + "/models/{modelId}/components")
    @PreAuthorize(PLANNING_WRITE)
    public ProcessedModelDto storeComponents(@PathVariable Long projectId, @PathVariable Long modelId,
                                             @RequestBody ComponentTreeRequest request) {
        return service.storeComponentTree(projectId, modelId, request);
    }

    @GetMapping(BASE + "/models/{modelId}/file")
    @PreAuthorize(PLANNING_READ)
    public ResponseEntity<Resource> download(@PathVariable Long projectId, @PathVariable Long modelId) {
        FourDPlanningService.ModelFile file = service.file(projectId, modelId);
        return ResponseEntity.ok()
                .contentType(file.format() == CadFileFormat.GLB
                        ? MediaType.parseMediaType("model/gltf-binary")
                        : MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(file.size())
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(new FileSystemResource(file.path()));
    }

    @DeleteMapping(BASE + "/models/{modelId}")
    @PreAuthorize(PLANNING_WRITE)
    public ResponseEntity<Void> delete(@PathVariable Long projectId, @PathVariable Long modelId) {
        service.deleteModel(projectId, modelId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(BASE + "/models/{modelId}/assignments")
    @PreAuthorize(PLANNING_READ)
    public List<AssignmentDto> assignments(@PathVariable Long projectId, @PathVariable Long modelId) {
        return service.listAssignments(projectId, modelId);
    }

    @PutMapping(BASE + "/models/{modelId}/assignments")
    @PreAuthorize(PLANNING_WRITE)
    public List<AssignmentDto> assign(@PathVariable Long projectId, @PathVariable Long modelId,
                                      @RequestBody AssignRequest request) {
        return service.assign(projectId, modelId, request);
    }

    @PostMapping(BASE + "/models/{modelId}/assignments/remove")
    @PreAuthorize(PLANNING_WRITE)
    public Map<String, Integer> unassign(@PathVariable Long projectId, @PathVariable Long modelId,
                                         @RequestBody UnassignRequest request) {
        return Map.of("removed", service.unassign(projectId, modelId, request));
    }
}
