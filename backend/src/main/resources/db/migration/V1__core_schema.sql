-- Pulse core schema. All timestamps are TIMESTAMPTZ (UTC).
CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- ───────────────────────── Identity ─────────────────────────
CREATE TABLE users (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    email           VARCHAR(320) NOT NULL,
    password_hash   VARCHAR(100),
    full_name       VARCHAR(200) NOT NULL,
    avatar_url      VARCHAR(1000),
    email_verified  BOOLEAN NOT NULL DEFAULT FALSE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at   TIMESTAMPTZ
);
CREATE UNIQUE INDEX ux_users_email ON users (lower(email));

CREATE TABLE oauth_identities (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider          VARCHAR(30) NOT NULL,
    provider_user_id  VARCHAR(200) NOT NULL,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ux_oauth_provider_user UNIQUE (provider, provider_user_id)
);
CREATE INDEX ix_oauth_user ON oauth_identities(user_id);

-- Refresh tokens: only SHA-256 hashes are stored. family_id groups a rotation chain so that
-- reuse of a rotated token revokes the whole family (token theft detection).
CREATE TABLE refresh_tokens (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id      UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    family_id    UUID NOT NULL,
    token_hash   VARCHAR(64) NOT NULL UNIQUE,
    expires_at   TIMESTAMPTZ NOT NULL,
    rotated_at   TIMESTAMPTZ,
    revoked_at   TIMESTAMPTZ,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    user_agent   VARCHAR(300),
    ip_address   VARCHAR(64)
);
CREATE INDEX ix_refresh_user ON refresh_tokens(user_id);
CREATE INDEX ix_refresh_family ON refresh_tokens(family_id);

-- Single-use tokens for email verification and password reset.
CREATE TABLE user_tokens (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_type  VARCHAR(30) NOT NULL,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_user_tokens_user ON user_tokens(user_id, token_type);

-- ───────────────────────── Tenancy ─────────────────────────
CREATE TABLE organizations (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name               VARCHAR(120) NOT NULL,
    slug               VARCHAR(80) NOT NULL UNIQUE,
    owner_id           UUID NOT NULL REFERENCES users(id),
    subscription_plan  VARCHAR(20) NOT NULL DEFAULT 'FREE',
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE organization_members (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id    UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    user_id            UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role               VARCHAR(20) NOT NULL,
    membership_status  VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',
    joined_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ux_org_member UNIQUE (organization_id, user_id)
);
CREATE INDEX ix_member_user ON organization_members(user_id);

CREATE TABLE invitations (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    email            VARCHAR(320) NOT NULL,
    role             VARCHAR(20) NOT NULL,
    token_hash       VARCHAR(64) NOT NULL UNIQUE,
    invited_by       UUID NOT NULL REFERENCES users(id),
    status           VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    expires_at       TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    responded_at     TIMESTAMPTZ
);
CREATE INDEX ix_invitations_org ON invitations(organization_id, status);

-- ───────────────────────── Monitors ─────────────────────────
CREATE TABLE monitors (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id          UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    name                     VARCHAR(120) NOT NULL,
    target_url               TEXT NOT NULL,
    monitor_type             VARCHAR(20) NOT NULL DEFAULT 'HTTP',
    http_method              VARCHAR(10) NOT NULL DEFAULT 'GET',
    request_header_names     JSONB NOT NULL DEFAULT '[]',
    encrypted_secret_config  BYTEA,
    request_body             TEXT,
    expected_status_codes    JSONB NOT NULL DEFAULT '[200,201,202,203,204]',
    response_assertions      JSONB NOT NULL DEFAULT '[]',
    interval_seconds         INTEGER NOT NULL,
    timeout_ms               INTEGER NOT NULL DEFAULT 10000,
    failure_threshold        INTEGER NOT NULL DEFAULT 2,
    recovery_threshold       INTEGER NOT NULL DEFAULT 2,
    latency_threshold_ms     INTEGER,
    follow_redirects         BOOLEAN NOT NULL DEFAULT TRUE,
    ssl_expiry_days          INTEGER NOT NULL DEFAULT 14,
    heartbeat_token          VARCHAR(64) UNIQUE,
    last_heartbeat_at        TIMESTAMPTZ,
    target_authorized        BOOLEAN NOT NULL DEFAULT FALSE,
    notification_channel_ids JSONB NOT NULL DEFAULT '[]',
    monitoring_region        VARCHAR(30) NOT NULL DEFAULT 'us-east-1',
    tags                     JSONB NOT NULL DEFAULT '[]',
    current_status           VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    consecutive_failures     INTEGER NOT NULL DEFAULT 0,
    consecutive_successes    INTEGER NOT NULL DEFAULT 0,
    consecutive_slow         INTEGER NOT NULL DEFAULT 0,
    is_active                BOOLEAN NOT NULL DEFAULT TRUE,
    next_check_at            TIMESTAMPTZ,
    last_checked_at          TIMESTAMPTZ,
    last_response_time_ms    INTEGER,
    created_by               UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_type CHECK (monitor_type IN ('HTTP','KEYWORD','JSON','TCP','DNS','SSL','HEARTBEAT')),
    CONSTRAINT ck_interval CHECK (interval_seconds IN (30,60,300,600,900,1800,3600)),
    CONSTRAINT ck_timeout CHECK (timeout_ms BETWEEN 500 AND 30000),
    CONSTRAINT ck_thresholds CHECK (failure_threshold BETWEEN 1 AND 10 AND recovery_threshold BETWEEN 1 AND 10)
);
CREATE INDEX ix_monitors_org ON monitors(organization_id);
-- The scheduler's hot path: due, active monitors ordered by due time.
CREATE INDEX ix_monitors_due ON monitors(next_check_at) WHERE is_active;

CREATE TABLE monitor_executions (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    monitor_id        UUID NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    scheduled_at      TIMESTAMPTZ NOT NULL,
    execution_status  VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count     INTEGER NOT NULL DEFAULT 0,
    manual            BOOLEAN NOT NULL DEFAULT FALSE,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at      TIMESTAMPTZ,
    CONSTRAINT ux_execution_monitor_time UNIQUE (monitor_id, scheduled_at)
);
CREATE INDEX ix_executions_status ON monitor_executions(execution_status, created_at);

-- Raw results, range-partitioned by day on checked_at. PK must include the partition key.
CREATE TABLE health_checks (
    id                       UUID NOT NULL DEFAULT gen_random_uuid(),
    execution_id             UUID NOT NULL,
    monitor_id               UUID NOT NULL,
    organization_id          UUID NOT NULL,
    checked_at               TIMESTAMPTZ NOT NULL,
    response_time_ms         INTEGER,
    http_status_code         INTEGER,
    dns_time_ms              INTEGER,
    connection_time_ms       INTEGER,
    tls_time_ms              INTEGER,
    ttfb_ms                  INTEGER,
    response_size_bytes      BIGINT,
    is_successful            BOOLEAN NOT NULL,
    error_type               VARCHAR(40),
    sanitized_error_message  TEXT,
    monitoring_region        VARCHAR(30) NOT NULL,
    in_maintenance           BOOLEAN NOT NULL DEFAULT FALSE,
    PRIMARY KEY (id, checked_at),
    CONSTRAINT ux_health_check_execution UNIQUE (execution_id, checked_at)
) PARTITION BY RANGE (checked_at);
CREATE INDEX ix_health_checks_monitor_time ON health_checks (monitor_id, checked_at DESC);
CREATE INDEX ix_health_checks_org_time ON health_checks (organization_id, checked_at DESC);
CREATE TABLE health_checks_default PARTITION OF health_checks DEFAULT;

-- Creates daily partitions for [start_day, start_day + days). Idempotent.
CREATE OR REPLACE FUNCTION pulse_ensure_health_check_partitions(start_day DATE, days INTEGER)
RETURNS VOID LANGUAGE plpgsql AS $$
DECLARE d DATE; part TEXT;
BEGIN
  FOR i IN 0..days-1 LOOP
    d := start_day + i;
    part := 'health_checks_' || to_char(d, 'YYYYMMDD');
    IF to_regclass(part) IS NULL THEN
      EXECUTE format('CREATE TABLE %I PARTITION OF health_checks FOR VALUES FROM (%L) TO (%L)',
                     part, d::timestamp AT TIME ZONE 'UTC', (d + 1)::timestamp AT TIME ZONE 'UTC');
    END IF;
  END LOOP;
END $$;

-- Hourly rollups. latency_histogram holds counts per fixed bucket so that percentiles can be
-- re-derived when combining periods (percentiles themselves are never averaged).
CREATE TABLE aggregated_metrics (
    monitor_id                   UUID NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    organization_id              UUID NOT NULL,
    aggregation_period           VARCHAR(10) NOT NULL,
    period_start                 TIMESTAMPTZ NOT NULL,
    total_checks                 BIGINT NOT NULL,
    successful_checks            BIGINT NOT NULL,
    failed_checks                BIGINT NOT NULL,
    maintenance_checks           BIGINT NOT NULL DEFAULT 0,
    average_latency_ms           DOUBLE PRECISION,
    minimum_latency_ms           INTEGER,
    maximum_latency_ms           INTEGER,
    p50_latency_ms               DOUBLE PRECISION,
    p95_latency_ms               DOUBLE PRECISION,
    p99_latency_ms               DOUBLE PRECISION,
    latency_histogram            JSONB NOT NULL DEFAULT '[]',
    PRIMARY KEY (monitor_id, aggregation_period, period_start)
);
CREATE INDEX ix_agg_org_period ON aggregated_metrics(organization_id, aggregation_period, period_start);

-- ───────────────────────── Incidents ─────────────────────────
CREATE TABLE incidents (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id   UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    monitor_id        UUID REFERENCES monitors(id) ON DELETE SET NULL,
    incident_type     VARCHAR(20) NOT NULL DEFAULT 'DOWNTIME',
    title             VARCHAR(200) NOT NULL,
    description       TEXT,
    severity          VARCHAR(20) NOT NULL,
    status            VARCHAR(20) NOT NULL,
    assigned_to       UUID REFERENCES users(id) ON DELETE SET NULL,
    started_at        TIMESTAMPTZ NOT NULL,
    acknowledged_at   TIMESTAMPTZ,
    acknowledged_by   UUID REFERENCES users(id) ON DELETE SET NULL,
    resolved_at       TIMESTAMPTZ,
    duration_seconds  BIGINT,
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_incidents_org_status ON incidents(organization_id, status, started_at DESC);
CREATE INDEX ix_incidents_monitor ON incidents(monitor_id, started_at DESC);
-- Deduplication: at most one open automatic incident of a given type per monitor.
CREATE UNIQUE INDEX ux_incident_open_per_monitor ON incidents(monitor_id, incident_type)
    WHERE status <> 'RESOLVED' AND monitor_id IS NOT NULL;

CREATE TABLE incident_events (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    incident_id        UUID NOT NULL REFERENCES incidents(id) ON DELETE CASCADE,
    event_type         VARCHAR(30) NOT NULL,
    event_description  TEXT,
    user_id            UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_incident_events_incident ON incident_events(incident_id, created_at);

-- ───────────────────────── Notifications ─────────────────────────
CREATE TABLE notification_channels (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id          UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    channel_type             VARCHAR(20) NOT NULL,
    channel_name             VARCHAR(120) NOT NULL,
    encrypted_configuration  BYTEA NOT NULL,
    config_preview           VARCHAR(200),
    is_active                BOOLEAN NOT NULL DEFAULT TRUE,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_channels_org ON notification_channels(organization_id);

CREATE TABLE notification_deliveries (
    id                       UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id          UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    incident_id              UUID REFERENCES incidents(id) ON DELETE SET NULL,
    channel_id               UUID NOT NULL REFERENCES notification_channels(id) ON DELETE CASCADE,
    event_type               VARCHAR(40) NOT NULL,
    payload                  JSONB NOT NULL,
    idempotency_key          VARCHAR(200) NOT NULL UNIQUE,
    delivery_status          VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count            INTEGER NOT NULL DEFAULT 0,
    last_attempt_at          TIMESTAMPTZ,
    delivered_at             TIMESTAMPTZ,
    sanitized_error_message  TEXT,
    created_at               TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_deliveries_org ON notification_deliveries(organization_id, created_at DESC);

CREATE TABLE in_app_notifications (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    title            VARCHAR(200) NOT NULL,
    body             TEXT,
    incident_id      UUID,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_inapp_org ON in_app_notifications(organization_id, created_at DESC);

-- ───────────────────────── API keys ─────────────────────────
CREATE TABLE api_keys (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    created_by       UUID REFERENCES users(id) ON DELETE SET NULL,
    name             VARCHAR(120) NOT NULL,
    key_prefix       VARCHAR(20) NOT NULL UNIQUE,
    key_hash         VARCHAR(64) NOT NULL,
    scopes           JSONB NOT NULL,
    last_used_at     TIMESTAMPTZ,
    usage_count      BIGINT NOT NULL DEFAULT 0,
    expires_at       TIMESTAMPTZ,
    revoked_at       TIMESTAMPTZ,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_api_keys_org ON api_keys(organization_id);

-- ───────────────────────── Status pages ─────────────────────────
CREATE TABLE status_pages (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    name             VARCHAR(120) NOT NULL,
    slug             VARCHAR(80) NOT NULL UNIQUE,
    custom_domain    VARCHAR(253) UNIQUE,
    description      TEXT,
    announcement     TEXT,
    branding_config  JSONB NOT NULL DEFAULT '{}',
    is_public        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_status_pages_org ON status_pages(organization_id);

CREATE TABLE status_page_components (
    id                     UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    status_page_id         UUID NOT NULL REFERENCES status_pages(id) ON DELETE CASCADE,
    monitor_id             UUID NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    component_name         VARCHAR(120) NOT NULL,
    component_description  TEXT,
    display_order          INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_components_page ON status_page_components(status_page_id, display_order);


-- ───────────────────────── Maintenance ─────────────────────────
CREATE TABLE maintenance_windows (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id    UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    title              VARCHAR(200) NOT NULL,
    description        TEXT,
    starts_at          TIMESTAMPTZ NOT NULL,
    ends_at            TIMESTAMPTZ NOT NULL,
    recurrence_config  JSONB,
    exclude_from_uptime BOOLEAN NOT NULL DEFAULT TRUE,
    created_by         UUID REFERENCES users(id) ON DELETE SET NULL,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_window CHECK (ends_at > starts_at)
);
CREATE INDEX ix_maintenance_org_time ON maintenance_windows(organization_id, starts_at, ends_at);

CREATE TABLE maintenance_window_monitors (
    maintenance_window_id  UUID NOT NULL REFERENCES maintenance_windows(id) ON DELETE CASCADE,
    monitor_id             UUID NOT NULL REFERENCES monitors(id) ON DELETE CASCADE,
    PRIMARY KEY (maintenance_window_id, monitor_id)
);
CREATE INDEX ix_mwm_monitor ON maintenance_window_monitors(monitor_id);

-- ───────────────────────── Audit ─────────────────────────
CREATE TABLE audit_logs (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    organization_id  UUID REFERENCES organizations(id) ON DELETE CASCADE,
    user_id          UUID,
    api_key_id       UUID,
    action           VARCHAR(60) NOT NULL,
    resource_type    VARCHAR(40),
    resource_id      UUID,
    request_id       VARCHAR(64),
    ip_address       VARCHAR(64),
    metadata         JSONB NOT NULL DEFAULT '{}',
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_org_time ON audit_logs(organization_id, created_at DESC);

-- ───────────────────────── Transactional outbox ─────────────────────────
-- Rows are written in the same transaction as the state change and relayed to RabbitMQ
-- with publisher confirms, giving at-least-once publication without dual-write races.
CREATE TABLE outbox_events (
    id            BIGSERIAL PRIMARY KEY,
    exchange      VARCHAR(100) NOT NULL,
    routing_key   VARCHAR(100) NOT NULL,
    event_type    VARCHAR(60) NOT NULL,
    payload       JSONB NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at  TIMESTAMPTZ,
    attempts      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX ix_outbox_unpublished ON outbox_events(id) WHERE published_at IS NULL;
