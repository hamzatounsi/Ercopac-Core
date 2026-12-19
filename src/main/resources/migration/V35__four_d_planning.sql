-- 4D Planning: CAD model versions, their assembly tree and links to existing Gantt tasks.
-- Note: Flyway is not on the classpath today; Hibernate (ddl-auto=update) creates these tables from
-- the fourd.domain entities. This script documents the schema and is safe to run on an existing
-- database (IF NOT EXISTS). project_id / task_id intentionally have no foreign key so the module
-- never blocks deleting projects or tasks in the existing Projectum modules.

CREATE TABLE IF NOT EXISTS project_3d_models (
    id                 BIGSERIAL PRIMARY KEY,
    organisation_id    BIGINT       NOT NULL,
    project_id         BIGINT       NOT NULL,
    version_number     INTEGER      NOT NULL,
    status             VARCHAR(20)  NOT NULL,
    active             BOOLEAN      NOT NULL DEFAULT FALSE,
    original_file_name VARCHAR(255) NOT NULL,
    storage_path       VARCHAR(300) NOT NULL,
    file_format        VARCHAR(10)  NOT NULL,
    file_size          BIGINT       NOT NULL,
    sha256             VARCHAR(64)  NOT NULL,
    component_count    INTEGER,
    length_unit        VARCHAR(20),
    uploaded_by_id     BIGINT,
    uploaded_by_name   VARCHAR(200),
    uploaded_at        TIMESTAMP    NOT NULL,
    processed_at       TIMESTAMP,
    CONSTRAINT uk_project_3d_models_version UNIQUE (project_id, version_number)
);
CREATE INDEX IF NOT EXISTS idx_project_3d_models_project ON project_3d_models (organisation_id, project_id);

CREATE TABLE IF NOT EXISTS model_components (
    id              BIGSERIAL PRIMARY KEY,
    model_id        BIGINT        NOT NULL REFERENCES project_3d_models (id),
    organisation_id BIGINT        NOT NULL,
    component_key   VARCHAR(512)  NOT NULL,
    parent_key      VARCHAR(512),
    name            VARCHAR(300)  NOT NULL,
    name_path       VARCHAR(4000) NOT NULL,
    depth           INTEGER       NOT NULL,
    sort_index      INTEGER       NOT NULL,
    has_geometry    BOOLEAN       NOT NULL,
    CONSTRAINT uk_model_components_key UNIQUE (model_id, component_key)
);
CREATE INDEX IF NOT EXISTS idx_model_components_model ON model_components (model_id, sort_index);

CREATE TABLE IF NOT EXISTS task_component_assignments (
    id              BIGSERIAL PRIMARY KEY,
    organisation_id BIGINT    NOT NULL,
    project_id      BIGINT    NOT NULL,
    model_id        BIGINT    NOT NULL REFERENCES project_3d_models (id),
    component_id    BIGINT    NOT NULL REFERENCES model_components (id),
    task_id         BIGINT    NOT NULL,
    assigned_by_id  BIGINT,
    assigned_at     TIMESTAMP NOT NULL,
    CONSTRAINT uk_task_component_assignments_component UNIQUE (model_id, component_id)
);
CREATE INDEX IF NOT EXISTS idx_task_component_assignments_model ON task_component_assignments (model_id);
CREATE INDEX IF NOT EXISTS idx_task_component_assignments_task ON task_component_assignments (task_id);
