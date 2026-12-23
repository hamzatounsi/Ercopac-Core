package com.ercopac.ercopac_tracker.fourd.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** Request and response bodies of the 4D Planning API. */
public final class FourDDtos {

    private FourDDtos() {
    }

    /** Feature switch as seen by the frontend; available even when the feature is disabled. */
    public record FourDConfigDto(boolean enabled, long maxUploadBytes, List<String> acceptedExtensions) {
    }

    public record ModelDto(
            Long id,
            Long projectId,
            Integer versionNumber,
            String status,
            boolean active,
            String originalFileName,
            String fileFormat,
            Long fileSize,
            String sha256,
            Integer componentCount,
            String lengthUnit,
            String uploadedByName,
            LocalDateTime uploadedAt,
            LocalDateTime processedAt) {
    }

    /**
     * Assembly tree parsed in the browser, column-wise to keep the payload small: node i has key
     * keys[i], name names[i], parent index parents[i] (-1 for a root, always smaller than i) and
     * geometry[i] when it references a solid.
     */
    public record ComponentTreeRequest(
            String lengthUnit,
            List<String> keys,
            List<String> names,
            List<Integer> parents,
            List<Boolean> geometry) {
    }

    public record ProcessedModelDto(ModelDto model, int carriedOverAssignments, int droppedAssignments) {
    }

    public record AssignmentDto(
            Long id,
            String componentKey,
            String componentName,
            boolean componentHasGeometry,
            Long taskId,
            String taskName,
            String wbsCode,
            LocalDate plannedStart,
            LocalDate plannedEnd) {
    }

    public record AssignRequest(Long taskId, List<String> componentKeys) {
    }

    public record UnassignRequest(List<String> componentKeys) {
    }
}
