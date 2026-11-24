ALTER TABLE monitors ADD COLUMN last_processed_scheduled_at TIMESTAMPTZ;
-- Preserve the latest known applied schedule for existing installations where the execution is retained.
UPDATE monitors m SET last_processed_scheduled_at = (
    SELECT max(e.scheduled_at) FROM monitor_executions e
    JOIN health_checks h ON h.execution_id = e.id AND h.monitor_id = m.id
    WHERE e.monitor_id = m.id AND h.checked_at = m.last_checked_at
) WHERE m.last_checked_at IS NOT NULL;
