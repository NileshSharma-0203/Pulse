.PHONY: up down infra backend frontend test e2e fmt
up:        ## Full stack in Docker
	docker compose up --build
down:
	docker compose down
infra:     ## Postgres, Redis, RabbitMQ, Mailpit only
	docker compose up -d postgres redis rabbitmq mailpit
backend:   ## Run all backend roles locally
	cd backend && ALLOW_PRIVATE_TARGETS=true DEFAULT_PLAN=TEAM mvn spring-boot:run
frontend:
	cd frontend && npm install && npm run dev
test:      ## Backend unit+integration and frontend unit tests
	cd backend && mvn verify
	cd frontend && npm run lint && npm run typecheck && npm test
e2e:       ## Requires `make up` in another terminal
	cd frontend && npx playwright test
fmt:
	terraform fmt -recursive infrastructure/terraform
