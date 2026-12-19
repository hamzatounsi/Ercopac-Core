package com.ercopac.ercopac_tracker.fourd.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Feature switch and limits of the 4D Planning module. Disabled unless
 * PROJECTUM_4D_PLANNING_ENABLED=true; when disabled every 4D endpoint answers 404 as if the
 * module did not exist.
 */
@Component
public class FourDPlanningProperties {

    private final boolean enabled;
    private final long maxUploadBytes;
    private final Path storageRoot;
    private final int maxComponents;

    public FourDPlanningProperties(
            @Value("${projectum.four-d-planning.enabled:false}") boolean enabled,
            @Value("${projectum.four-d-planning.max-upload-mb:100}") long maxUploadMb,
            @Value("${projectum.four-d-planning.storage-path:uploads/cad-models}") String storagePath,
            @Value("${projectum.four-d-planning.max-components:250000}") int maxComponents) {
        this.enabled = enabled;
        this.maxUploadBytes = maxUploadMb * 1024L * 1024L;
        this.storageRoot = Paths.get(storagePath).toAbsolutePath().normalize();
        this.maxComponents = maxComponents;
    }

    public boolean isEnabled() { return enabled; }
    public long getMaxUploadBytes() { return maxUploadBytes; }
    public Path getStorageRoot() { return storageRoot; }
    public int getMaxComponents() { return maxComponents; }

    public void requireEnabled() {
        if (!enabled) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Not found.");
    }
}
