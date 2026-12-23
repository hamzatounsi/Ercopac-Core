package com.ercopac.ercopac_tracker.fourd.domain;

/** Lifecycle of a model version. */
public enum ModelStatus {
    /** File stored; the browser has not yet sent the parsed component tree. */
    PROCESSING,
    /** Component tree stored; the version can carry task assignments. */
    READY,
    /** Replaced by a newer version; kept read-only for traceability. */
    ARCHIVED
}
