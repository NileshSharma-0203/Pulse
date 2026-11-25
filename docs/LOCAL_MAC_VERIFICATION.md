# Local verification on a Mac (Apple Silicon, 8 GB)

Written for: MacBook Pro M2, 8 GB RAM, Docker Desktop with about 3.8 GiB / 8 CPUs, Java 21. Everything runs natively
as linux/arm64; no emulation. Allow about 30–45 minutes.

## 0. Prerequisites
> Tip from the first Mac run: if Homebrew installed a newer JDK, Maven may use it instead of 21. Pin it for the backend:
> `export JAVA_HOME=$(/usr/libexec/java_home -v 21)`. Node 24 also works. `brew install gitleaks` enables the secret scan in `make security`.

```bash
docker version && docker compose version     # Docker Desktop running, Compose v2
java -version                                # 21 (only for running the backend tests yourself)
mvn -v                                       # 3.9+ (brew install maven), tests only
node -v                                      # 22.x (brew install node@22), frontend tests/E2E only
brew install k6                              # benchmarks only (optional)
```
Docker Desktop → Settings → Resources: give Docker **at least 4 GB** if you can. With 3.8 GiB, run one worker
(the default) and skip the 5-worker benchmark.

## 1. Unpack next to (not over) your current copy
```bash
cd ~/Downloads
shasum -a 256 pulse-v1.0.0-deployment-candidate.zip     # compare with the .sha256 file
unzip pulse-v1.0.0-deployment-candidate.zip -d pulse-v1.0.0
cd pulse-v1.0.0/pulse
```
A folder name without spaces avoids surprises in third-party tools; the scripts themselves quote paths.

## 2. Decide: fresh start, or keep your existing data?
Your current stack (`~/Downloads/pulse 2`) probably stores its data in volumes named after that folder:
```bash
docker volume ls | grep -E '_(pgdata|rabbitdata)$'
```
**Fresh start** (nothing important in the old stack): skip to step 3. The new release uses the fixed project name
`pulse`, so it creates new `pulse_*` volumes and does not touch the old ones.

**Keep existing data:**
1. Stop the old stack, from the old folder, **without** `-v`: `cd ~/Downloads/"pulse 2" && docker compose stop`
2. Check which schema it has:
   `docker run --rm -v pulse2_pgdata:/d alpine ls /d` should show Postgres files. After step 4 you can run
   `docker compose exec postgres psql -U pulse -d pulse -c "select version, description from flyway_schema_history order by 1"`.
   You need version 2 = *monitor result order* (the clean baseline). If version 2 has any other description,
   the database came from a different, unreleased build: **stop**, keep the volume, and restore from a baseline backup instead.
3. In the new folder, create `.env` (step 3), then copy these values **from the old `.env`**: `ENCRYPTION_KEY`
   (mandatory, or stored secrets become unreadable), `JWT_SECRET`, `POSTGRES_PASSWORD`. Add
   `COMPOSE_PROJECT_NAME=pulse2` (the prefix of your volumes). `scripts/preflight.sh` warns if it sees data volumes under
   another prefix.
4. If the old RabbitMQ was 3.13: `scripts/upgrade-rabbitmq-4.sh` (one time; it enables the feature flags 4.x needs and
   pins the node name).
5. If the API later reports `password authentication failed`: `scripts/rotate-db-password.sh`.

## 3. Set up and start
```bash
make setup          # or scripts/setup.sh: secrets → images (arm64) → datastores → migrations → app → verification
```
`make setup` never overwrites `.env` and never deletes volumes. Expected ending:
```
==> deployment verified
Pulse is running:  App http://localhost:3000 · Mail http://localhost:8025 · API docs http://localhost:8080/api/docs
```

## 4. Click through (10 minutes)
1. http://localhost:3000 → Create account → open the verification mail at http://localhost:8025 → sign in → create an organization.
2. New monitor → URL `http://e2e-target:8080/health` → within ~1 minute it shows **Operational**. On the monitor page, check
   the **Latest check timing** card (DNS / Connect / Server) and the **FaultLens · Experimental** card.
3. Settings → Account → **Set up two-factor authentication** → scan the QR code with your authenticator app → enter the code →
   save the recovery codes → sign out → sign in again: you are asked for a code.
4. Status pages → create one with that monitor → open the public page → subscribe with any address → confirm via Mailpit.
5. Operator console: put your email in `PLATFORM_ADMIN_EMAILS` in `.env`, run `make dev`, sign in again → **Platform**
   appears in the sidebar (kill switches, suspensions, top destinations).

## 5. Automated checks
```bash
make verify                     # health, one image across roles, non-root, read-only FS, ports
make backup && make restore-verify
make stop                       # free memory before the test suite (volumes are kept)
make test-backend               # ~10 min: 223 unit + 41 integration tests (Testcontainers), coverage summary
make test-frontend              # lint, typecheck, 30 unit tests, production build
make dev && (cd frontend && npx playwright install chromium) && make e2e    # 3 browser journeys incl. full 2FA
make security                   # Trivy (images, config, secrets, SBOM), npm audit, OWASP (set NVD_API_KEY to speed it up)
CHECKS=1000 tests/performance/run-local-benchmarks.sh 1 3                # optional
```
E2E note: registration is limited to 5 per IP per 10 minutes. If you rerun the journeys quickly you will see
"Too many requests". Wait 10 minutes; the limit is intentional.

## 6. What "good" looks like
| Check | Expected |
|---|---|
| `make verify` | every line `ok`, ends with `deployment verified` |
| `make test-backend` | `Tests run: …, Failures: 0, Errors: 0` twice (unit, integration), critical branch coverage ≥ 80% |
| `make test-frontend` | lint clean, `30 passed`, build succeeds |
| `make e2e` | `3 passed` |
| `make restore-verify` | `failed_migrations=0`, `orphan_*=0`, `restore verified` |
| `make security` | no unexcepted HIGH/CRITICAL in production images. Run it here with `APK_UPGRADE=true` (the default on your Mac): the sandbox build could not run `apk upgrade`, so its Postgres image still carried 1 fixable libxml2 finding |

Please send back the outputs of `make verify`, `make test-backend` (last 30 lines), `make e2e` and `make security`. These are
the release-readiness items marked *Implemented but unverified on macOS/arm64*.

## Troubleshooting
| Symptom | Fix |
|---|---|
| A container exits with code 137 | Out of memory: give Docker more memory, or stop the observability profile and extra workers |
| `password authentication failed` | `scripts/rotate-db-password.sh` |
| `Migrations have failed validation` | The database was created by another build; see step 2.2. Do not run `flyway repair` blindly |
| RabbitMQ restarts with feature-flag errors | `scripts/upgrade-rabbitmq-4.sh` |
| Monitors stay **Pending** | Kill switch? (`/app/admin`); `docker compose logs worker scheduler` |
