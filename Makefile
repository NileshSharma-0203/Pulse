# Pulse developer commands. Every target is a thin wrapper around scripts/ (usable without make).
# None of them deletes volumes or data.
.PHONY: help setup dev stop status logs test test-backend test-frontend e2e coverage security build verify \
        backup restore-verify upgrade-rabbitmq prod-preflight prod-deploy prod-rollback fmt tf-validate bench release

help:            ## list targets
	@grep -E '^[a-z-]+:.*##' $(MAKEFILE_LIST) | sed 's/:.*##/\t/' | expand -t 20

setup:           ## first run: prerequisites, secrets (.env), images, start, verify
	scripts/setup.sh
dev:             ## start/update the local stack (keeps data)
	docker compose up -d --wait
stop:            ## stop containers, keep volumes
	scripts/stop.sh
status:          ## container status and health
	docker compose ps
logs:            ## follow backend logs
	docker compose logs -f --tail=100 api scheduler worker incident notifier

test: test-backend test-frontend   ## all automated tests (backend unit+integration, frontend unit)
test-backend:    ## JUnit unit + Testcontainers integration tests, JaCoCo report
	cd backend && mvn -B verify -Ddependency-check.skip=true
	python3 scripts/coverage-summary.py
test-frontend:   ## lint, typecheck, unit tests, production build
	cd frontend && npm ci && npm run lint && npm run typecheck && npm test && npm run build
e2e:             ## Playwright against the running stack (make dev first)
	cd frontend && npx playwright test --trace off
coverage:        ## coverage summary of the last backend run
	python3 scripts/coverage-summary.py

security:        ## Trivy images+config+secrets+SBOM, npm audit, OWASP Dependency-Check (NVD_API_KEY recommended)
	scripts/security-scan.sh
build:           ## build all images with one version tag (PULSE_VERSION from .env)
	scripts/build-images.sh
verify:          ## health, identical backend image across roles, hardening checks
	scripts/verify-deployment.sh

backup:          ## pg_dump + RabbitMQ definitions + sha256, with retention
	scripts/backup.sh
restore-verify:  ## restore newest backup into a disposable DB and check integrity
	scripts/restore.sh --verify latest
upgrade-rabbitmq: ## one-time 3.13 -> 4.2 upgrade of an existing volume
	scripts/upgrade-rabbitmq-4.sh

prod-preflight:  ## validate .env.production
	scripts/preflight.sh --production
prod-deploy:     ## deploy VERSION=x.y.z on a single host (docker-compose.prod.yml)
	scripts/deploy-compose.sh $(VERSION)
prod-rollback:   ## roll back to the previous version
	scripts/rollback.sh

bench:           ## k6 benchmarks against the local stack (see tests/performance/README.md)
	tests/performance/run-local-benchmarks.sh
fmt:
	terraform fmt -recursive infrastructure/terraform
tf-validate:     ## terraform fmt -check + validate (no cloud access needed)
	terraform fmt -check -recursive infrastructure/terraform
	for d in bootstrap environments/staging environments/production; do (cd infrastructure/terraform/$$d && terraform init -backend=false -input=false >/dev/null && terraform validate); done

release:         ## build dist/<name>.zip from committed files (+ history bundle, sha256)
	scripts/package-release.sh pulse-v$(or $(VERSION),1.0.0)-deployment-candidate
