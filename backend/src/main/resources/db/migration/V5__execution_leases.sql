-- Execution leases with fencing tokens (Pulse v1.0).
-- A worker may only execute a check while it holds an unexpired lease. Every claim takes a new,
-- strictly increasing token from execution_fencing_seq; the result processor accepts a result
-- only if it carries the execution's CURRENT token, so a slow "zombie" worker whose lease expired
-- and was re-assigned can never complete the execution or move monitor state.
CREATE SEQUENCE execution_fencing_seq;
ALTER TABLE monitor_executions ADD COLUMN lease_owner VARCHAR(120);
ALTER TABLE monitor_executions ADD COLUMN lease_token BIGINT;
ALTER TABLE monitor_executions ADD COLUMN lease_expires_at TIMESTAMPTZ;
CREATE INDEX ix_executions_lease ON monitor_executions(lease_expires_at) WHERE execution_status = 'RUNNING';
