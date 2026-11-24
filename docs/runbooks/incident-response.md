# Runbook: Pulse platform incidents

Dashboards: Grafana "Pulse overview", CloudWatch alarms (SNS `pulse-<env>-alerts`).

## Checks are late or missing (scheduler lag ↑, coverage warnings in UI)
1. `pulse_scheduler_lag_ms` high? Check the scheduler task is running (`aws ecs describe-services … pulse-<env>-scheduler`).
2. `pulse_outbox_backlog` growing? The relay can't reach RabbitMQ — check broker health, credentials and the security group.
3. `monitor.execution.queue` depth growing? Workers are saturated or failing:
   * scale: `aws ecs update-service --cluster pulse-<env> --service pulse-<env>-worker --desired-count N`
   * look for `Check task … failed` in worker logs (decryption errors mean `ENCRYPTION_KEY` changed — **never rotate it without re-encrypting**).
4. Messages in `monitor.dead-letter.queue`: inspect in the RabbitMQ console; they are infra failures, not target failures. Purge after fixing the cause; the next schedule recreates the work.

## Notifications not arriving
1. Integrations → Delivery history shows status and the sanitized error per attempt.
2. `notification.dead-letter.queue` > 0 alarm: permanent failures (4xx from webhook, SMTP auth).
3. `SUPPRESSED` with "Throttled" = more than 30 notifications per channel in 10 minutes (alert storm protection).

## Database pressure
* High CPU: check Performance Insights for analytics queries over large ranges; check `DataMaintenanceJobs` ran (partitions exist for today: `\dt health_checks_*`).
* Missing future partitions → rows land in `health_checks_default`. Run the job manually:
  `SELECT pulse_ensure_health_check_partitions(current_date, 7);`
  (If the default partition already holds rows for a day, move them before creating that partition.)

## Rolling back a bad deploy
`./scripts/deploy-ecs.sh <env> --rollback` (re-deploys the previous task-definition revisions).
ECS circuit breakers also roll back automatically when new tasks fail health checks.

## Rotating secrets
* `JWT_SECRET`: update in Secrets Manager and redeploy; every user signs in again.
* DB password: RDS-managed rotation; redeploy tasks to pick up the new value.
* `ENCRYPTION_KEY`: **requires re-encryption** of `monitors.encrypted_secret_config` and
  `notification_channels.encrypted_configuration` (decrypt with the old key, encrypt with the new)
  — a key-versioning scheme is a planned improvement (the ciphertext already carries a version byte).
