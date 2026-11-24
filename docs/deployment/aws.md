# Deploying to AWS

## 0. Prerequisites
AWS account, a Route 53 hosted zone, Terraform ≥ 1.9, an SES (or other SMTP) identity, a GitHub repo.

## 1. Bootstrap (once per account)
```bash
cd infrastructure/terraform/bootstrap
terraform init
terraform apply -var github_repository=you/pulse -var state_bucket_name=you-pulse-tfstate
```
Outputs the GitHub deploy role ARN and the ECR repositories.

## 2. First images
CI pushes images tagged with the commit SHA. For the first apply, push one manually or run the
Deploy workflow's build job, then note the tag.

## 3. Environment
Edit `environments/staging/main.tf`: the backend bucket, `domain_name`, `route53_zone`, `mail_from`, `alert_email`.
```bash
cd infrastructure/terraform/environments/staging
terraform init
terraform apply -var image_tag=<sha> -var smtp_username=... -var smtp_password=...
```
This creates the VPC, ALB with ACM TLS, ECS services (api, scheduler, worker, incident, notifier,
frontend), RDS PostgreSQL (password managed by RDS in Secrets Manager), ElastiCache Redis (TLS +
auth), Amazon MQ RabbitMQ, the app secret (JWT and encryption keys generated), S3 assets bucket,
SNS alert topic and CloudWatch alarms.

## 4. CI/CD
Set the repo secret `AWS_DEPLOY_ROLE_ARN`, variables `STAGING_URL` / `PRODUCTION_URL`, and
create GitHub environments `staging` and `production` (add required reviewers to production).
* Push to `main` → build, scan, push to ECR, roll staging, smoke test.
* Production → run **Deploy** manually with the tested SHA; failure triggers rollback.

## 5. Migrations
Flyway runs when the `api` service starts. Write **expand/contract** migrations (add columns
nullable, backfill, then enforce in a later release) so old and new tasks can run side by side
during a rolling deploy.

## Cost notes
Staging uses a single NAT gateway, `db.t4g.micro`, `cache.t4g.micro` and a single-instance
`mq.t3.micro`. Production enables Multi-AZ RDS, a clustered broker and NAT per AZ. Scale workers
before scaling the database: workers are cheap, connections are not (HikariCP 15 per task).
