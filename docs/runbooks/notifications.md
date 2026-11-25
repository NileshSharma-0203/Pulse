# Runbook: notification failures (`PulseNotificationFailures`)

1. Which channel types? `pulse_notifications_total{result="failed_attempt"}` by `channel`.
2. Delivery history per channel: in the app (Integrations → channel → deliveries) or `SELECT c.channel_type, d.delivery_status, left(d.sanitized_error_message,80), count(*) FROM notification_deliveries d JOIN notification_channels c ON c.id = d.channel_id GROUP BY 1,2,3;`.
3. Typical causes: customer webhook returning 4xx (permanent, not retried — customer must fix), 5xx/timeouts (retried 6× with backoff 10 s→160 s, then DLQ), SMTP credentials/quota (all EMAIL failing at once — check `SMTP_*`, provider dashboard), destination now resolving to a private address (blocked by SSRF guard in production, permanent).
4. Throttling per channel is expected during incident storms; deliveries are delayed, not dropped.
5. After fixing a platform-side cause, replay `notification.dead-letter.queue` (see dead-letter-queue.md).
