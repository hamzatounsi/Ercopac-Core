package com.ercopac.ercopac_tracker.fourd.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Inserts the assembly tree of a model version in JDBC batches. A large CAD assembly has tens of
 * thousands of nodes; IDENTITY ids disable Hibernate insert batching, so persisting them one entity
 * at a time would take a request-blocking minute instead of about a second.
 */
@Component
public class ModelComponentBulkWriter {

    private static final int BATCH_SIZE = 1000;
    private static final String INSERT = "insert into model_components "
            + "(model_id, organisation_id, component_key, parent_key, name, name_path, depth, sort_index, has_geometry) "
            + "values (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbcTemplate;

    public ModelComponentBulkWriter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record Row(String key, String parentKey, String name, String namePath, int depth, int sortIndex,
                      boolean hasGeometry) {
    }

    public void insert(Long modelId, Long organisationId, List<Row> rows) {
        for (int from = 0; from < rows.size(); from += BATCH_SIZE) {
            List<Object[]> batch = new ArrayList<>(BATCH_SIZE);
            for (Row r : rows.subList(from, Math.min(rows.size(), from + BATCH_SIZE))) {
                batch.add(new Object[]{modelId, organisationId, r.key(), r.parentKey(), r.name(), r.namePath(),
                        r.depth(), r.sortIndex(), r.hasGeometry()});
            }
            jdbcTemplate.batchUpdate(INSERT, batch);
        }
    }
}
