ALTER TABLE project_tasks ADD COLUMN IF NOT EXISTS calendar_id BIGINT;
ALTER TABLE project_tasks
  ADD CONSTRAINT fk_project_tasks_calendar
  FOREIGN KEY (calendar_id) REFERENCES project_calendars(id) ON DELETE SET NULL;
CREATE INDEX IF NOT EXISTS idx_project_tasks_calendar ON project_tasks(calendar_id);