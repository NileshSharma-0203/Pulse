-- Pulse v1.0 (V3): session revocation, suspension, platform kill switches, per-destination tracking.
-- Additive only: no existing column is dropped or altered destructively.

ALTER TABLE users ADD COLUMN sessions_valid_after TIMESTAMPTZ NOT NULL DEFAULT 'epoch';
ALTER TABLE users ADD COLUMN suspended_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN suspension_reason VARCHAR(500);

ALTER TABLE organizations ADD COLUMN suspended_at TIMESTAMPTZ;
ALTER TABLE organizations ADD COLUMN suspension_reason VARCHAR(500);

-- Destination host, denormalised for per-destination quotas and abuse reporting.
ALTER TABLE monitors ADD COLUMN target_host VARCHAR(253);
UPDATE monitors SET target_host = lower(substring(target_url from '^[a-z]+://([^/:\[\]]+)'))
 WHERE monitor_type NOT IN ('HEARTBEAT', 'DNS') AND target_url !~ '^[a-z]+://\[';
-- Bracketed IPv6 literals, e.g. http://[2606:4700::1111]:8080/ -> 2606:4700::1111
UPDATE monitors SET target_host = lower(substring(target_url from '^[a-z]+://\[([0-9A-Fa-f:.]+)\]'))
 WHERE target_url ~ '^[a-z]+://\[';
UPDATE monitors SET target_host = lower(target_url) WHERE monitor_type = 'DNS';
CREATE INDEX ix_monitors_target_host ON monitors(target_host);
CREATE INDEX ix_monitors_created_by ON monitors(created_by);

-- Platform-wide switches (e.g. scheduling_paused) controlled by platform administrators.
CREATE TABLE platform_settings (
    setting_key    VARCHAR(60) PRIMARY KEY,
    setting_value  VARCHAR(500) NOT NULL,
    updated_by     UUID,
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
INSERT INTO platform_settings (setting_key, setting_value) VALUES
  ('scheduling_paused', 'false'),
  ('checks_paused', 'false');

CREATE TABLE platform_audit_logs (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    admin_email  VARCHAR(320) NOT NULL,
    action       VARCHAR(60) NOT NULL,
    target_type  VARCHAR(40),
    target_id    VARCHAR(80),
    reason       VARCHAR(500),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
