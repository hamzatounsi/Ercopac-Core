-- N° Commessa of tickets (tickets.project_number): fill it from the linked Projectum project where it is still empty.
-- Reference only, like the other scripts here: Flyway is not on the classpath and nothing runs this file automatically.
-- Run it by hand (psql) on a database you chose, after a backup. Idempotent: a second run changes 0 rows.
--
-- Covers tickets linked to a Projectum project (project_id set) whose saved number is NULL or blank. V30 /
-- TicketingSchemaCompatibilityMigration only filled rows whose project_name was NULL as well, so these were missed.
-- Numbers typed by hand are never overwritten. Tickets whose N° Commessa comes from their equipment's project are
-- NOT written here: the API resolves those at read time (TicketProjectNumbers), so they follow the equipment.

-- 1. Preview (read only): tickets without a saved number and where the list now takes it from
SELECT CASE
         WHEN t.project_id IS NOT NULL THEN 'linked project (filled by step 2)'
         WHEN t.project_name IS NOT NULL THEN 'manual project without number (stays empty)'
         WHEN e.project_id IS NOT NULL OR cp.project_number IS NOT NULL THEN 'equipment project (resolved at read time)'
         ELSE 'no source (shows -)'
       END AS source,
       count(*) AS tickets
FROM tickets t
LEFT JOIN ticket_customer_equipment e ON e.id = t.equipment_id
LEFT JOIN ticket_customer_projects cp ON cp.id = e.customer_project_id
WHERE NULLIF(TRIM(t.project_number), '') IS NULL
GROUP BY 1
ORDER BY 2 DESC;

-- 2. Backfill
BEGIN;
UPDATE tickets t
SET project_number = TRIM(p.code)
FROM projects p
WHERE t.project_id = p.id
  AND NULLIF(TRIM(t.project_number), '') IS NULL
  AND NULLIF(TRIM(p.code), '') IS NOT NULL;
COMMIT;
