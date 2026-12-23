package com.ercopac.ercopac_tracker.fourd.domain;

import java.util.Locale;
import java.util.Optional;

/** CAD formats accepted by the 4D Planning upload. */
public enum CadFileFormat {
    STEP, GLB;

    /** Format for a (sanitised) file name, by extension. */
    public static Optional<CadFileFormat> fromFileName(String fileName) {
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        if (name.endsWith(".stp") || name.endsWith(".step")) return Optional.of(STEP);
        if (name.endsWith(".glb")) return Optional.of(GLB);
        return Optional.empty();
    }

    public String storageExtension() {
        return this == STEP ? ".stp" : ".glb";
    }
}
