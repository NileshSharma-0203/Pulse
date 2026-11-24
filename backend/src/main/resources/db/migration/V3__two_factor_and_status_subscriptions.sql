-- Pulse v1.0: TOTP two-factor authentication and status page email subscriptions.

ALTER TABLE users ADD COLUMN totp_secret_encrypted BYTEA;     -- AES-GCM, set while enrolling
ALTER TABLE users ADD COLUMN totp_enabled_at TIMESTAMPTZ;
ALTER TABLE users ADD COLUMN totp_last_used_step BIGINT;      -- replay protection

CREATE TABLE user_recovery_codes (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash   VARCHAR(64) NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_recovery_codes_user ON user_recovery_codes(user_id);

-- Short-lived challenge issued after a correct password when 2FA is enabled.
CREATE TABLE mfa_challenges (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    token_hash  VARCHAR(64) NOT NULL UNIQUE,
    attempts    INTEGER NOT NULL DEFAULT 0,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE status_page_subscribers (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    status_page_id      UUID NOT NULL REFERENCES status_pages(id) ON DELETE CASCADE,
    email               VARCHAR(320) NOT NULL,
    confirm_token_hash  VARCHAR(64),
    manage_token_hash   VARCHAR(64) NOT NULL UNIQUE,
    manage_token_encrypted BYTEA NOT NULL,              -- needed to embed the manage link in later emails
    confirmed_at        TIMESTAMPTZ,
    notify_incidents    BOOLEAN NOT NULL DEFAULT TRUE,
    notify_maintenance  BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    unsubscribed_at     TIMESTAMPTZ,
    CONSTRAINT ux_status_subscriber UNIQUE (status_page_id, email)
);
CREATE INDEX ix_status_subscribers_page ON status_page_subscribers(status_page_id) WHERE confirmed_at IS NOT NULL AND unsubscribed_at IS NULL;

CREATE TABLE status_subscriber_deliveries (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    subscriber_id   UUID NOT NULL REFERENCES status_page_subscribers(id) ON DELETE CASCADE,
    incident_id     UUID,
    event_type      VARCHAR(40) NOT NULL,
    idempotency_key VARCHAR(200) NOT NULL UNIQUE,
    delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    attempt_count   INTEGER NOT NULL DEFAULT 0,
    last_error      VARCHAR(300),
    delivered_at    TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
