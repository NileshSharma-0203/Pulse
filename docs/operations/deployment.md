# Production deployment guide

Two supported targets:

| | Single host (`docker-compose.prod.yml`) | AWS (`infrastructure/terraform`) |
|---|---|---|
| Status in this release | Configured, validated with `docker compose config` and the same hardening checks as dev; **not deployed to a real host** | `terraform validate` passes; **never applied** (no account was used) |
| Cost | ≈ $60/month (see `cost-estimate.md`) | ≈ $210 staging / ≈ $1,060 production |
| HA | None (one host); recovery via backups | Multi-AZ RDS and broker cluster, ECS rolling deploys |

Start with the single host unless you need managed HA.

---

## A. Single host (Docker Compose + Caddy TLS)

### Requirements
- A Linux VM (amd64 or arm64), 4 vCPU and 8 GB recommended, Docker Engine 24+ with Compose v2.
- A DNS A/AAAA record for your domain pointing at the host. Ports 80 and 443 reachable (Caddy obtains a Let's Encrypt certificate).
- An SMTP provider (Amazon SES, Postmark, Resend…). Without it there is no email verification or alerting.
- Only ports 80/443 are published. Postgres, Redis and RabbitMQ sit on an internal network.

### 1. Get the code and create the production env file
```bash
unzip pulse-v1.0.0-deployment-candidate.zip && cd pulse
scripts/generate-secrets.sh --production     # .env.production (600) + infrastructure/deployment/redis/redis.conf
```
Edit `.env.production` and fill every `REQUIRED` value: `PULSE_VERSION`, `DOMAIN`, `ACME_EMAIL`,
`PUBLIC_BASE_URL`, `ALLOWED_ORIGINS` and the `SMTP_*` settings. Also set `PLATFORM_ADMIN_EMAILS` (your own
account, after you register it). Back up `.env.production` offline and encrypted: it holds
`ENCRYPTION_KEY`, without which stored secrets cannot be decrypted.

### 2. Images
Either build on the host:
```bash
DEV_IMAGES=false scripts/build-images.sh 1.0.0      # plain docker build; tags pulse/... for the prod compose file
```
or build and scan them in CI, push them to a private registry, and set `PULSE_IMAGE_REPO=registry.example.com/pulse`.
Do not deploy images that fail `make security`.

### 3. Preflight and deploy
```bash
scripts/preflight.sh --production
scripts/deploy-compose.sh 1.0.0
```
The deploy script:
1. Takes a database backup if Postgres is already running.
2. Starts the datastores.
3. Starts `api` (Flyway migrations), then the other roles and Caddy.
4. Runs `verify-deployment.sh` (health checks, a single image across roles, non-root users, read-only filesystems, only ports 80/443 published).
5. Records the previous version for rollback.

### 4. After the first deploy
- Register your account at `https://<DOMAIN>` and verify the email. Your address must be in `PLATFORM_ADMIN_EMAILS` for `/app/admin`.
- Turn on two-factor authentication for operator accounts (Settings → Account).
- Schedule backups, for example cron `17 3 * * * cd /opt/pulse && PULSE_TARGET=prod scripts/backup.sh`. **Copy `backups/` off the host** (S3 with object lock, or another machine).
- Run a restore drill monthly: `PULSE_TARGET=prod scripts/restore.sh --verify latest`.
- Monitoring: the production compose file ships no Prometheus. Scrape `/actuator/prometheus` on each role from your monitoring system over the `data` network, or run Prometheus on the host with `infrastructure/prometheus/` (the alert rules are in `alerts.yml`). The Caddyfile blocks `/actuator` from the internet. Also point an **external** uptime check at `https://<DOMAIN>/`, since a monitoring tool can't report its own outage.

### Upgrades
```bash
scripts/deploy-compose.sh 1.0.1         # backup → migrate → roll → verify
```
Migrations are forward-only and additive (expand/contract), so the previous application version keeps working on the new schema.

### Rollback
```bash
scripts/rollback.sh            # to the version recorded before the last deploy
scripts/rollback.sh 1.0.0      # or an explicit version
```
Containers only; volumes are untouched. If data itself must go back, use
`PULSE_TARGET=prod scripts/restore.sh --live backups/pulse-<timestamp>.dump`. That keeps the replaced
database as `pulse_previous` until you drop it.

### Existing RabbitMQ 3.13 data
Run `PULSE_TARGET=prod scripts/upgrade-rabbitmq-4.sh` once before the first 4.2 start (see the script header).

---

## B. AWS (Terraform, ECS Fargate)

> Applying this Terraform creates paid resources. Nothing in this repository applies it automatically.
> The deploy workflow is inert until you set the repository variable `AWS_DEPLOY_ENABLED=true`.

1. Review `infrastructure/terraform/environments/<env>/main.tf`: domain, Route 53 zone, sizes, and `mq_engine_version` (check what your region offers: `aws mq describe-broker-engine-types --engine-type RABBITMQ`).
2. Run `bootstrap/` once (state bucket and lock table), then for each environment: `terraform init`, then `terraform plan`. Read the plan, and only then run `terraform apply`.
3. Put the application secrets in the Secrets Manager secret the plan creates (`JWT_SECRET`, `ENCRYPTION_KEY`, `REDIS_URL`, `RABBITMQ_PASSWORD`, SMTP and OAuth). The database password is managed by RDS.
4. CI/CD: set up GitHub OIDC with the role in `AWS_DEPLOY_ROLE_ARN`, add required reviewers to the `production` environment, set `AWS_DEPLOY_ENABLED=true`. Pushes to `main` then build, scan and deploy to staging. Production is a manual promotion of a tested tag, with automatic rollback if the smoke test fails.
5. Connection budget: the per-role pools and maximum task counts are summed in `modules/platform/main.tf` (staging 85, production 179). Keep the total below the RDS instance's `max_connections`.

Full details of the AWS layout: `docs/deployment/aws.md`.
