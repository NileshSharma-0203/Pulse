# AWS cost estimate (Terraform as committed)

**Status: estimate only.** Nothing was deployed and no AWS account was used. Prices are
on-demand list prices for us-east-1 as known to the author at the time of writing; they were
**not** fetched live. Confirm in the [AWS Pricing Calculator](https://calculator.aws/) before
committing to a budget. Taxes, support plans, Savings Plans/RIs and free-tier credits are excluded.

Sizing is taken from `infrastructure/terraform/environments/*/main.tf` and
`modules/platform/main.tf` (minimum task counts; autoscaling adds Fargate cost on top).

## Production (`environments/production`)

| Component | Configuration | Unit price used | ≈ USD / month |
|---|---|---|---|
| ECS Fargate (x86) | api 2×(1 vCPU, 2 GB), worker 2×(1, 2), scheduler 1×(0.5, 1), incident 1×(0.5, 1), notifier 1×(0.25, 1), frontend 2×(0.25, 0.5) = 5.75 vCPU, 12 GB | $0.04048 /vCPU-h, $0.004445 /GB-h | 209 |
| RDS PostgreSQL 16 | db.t4g.medium, Multi-AZ, 100 GB gp3, 14-day backups | ≈$0.130 /h (Multi-AZ), $0.23 /GB-mo (Multi-AZ gp3) | 118 |
| ElastiCache Redis | cache.t4g.small, 1 node | ≈$0.032 /h | 23 |
| Amazon MQ (RabbitMQ) | mq.m5.large, CLUSTER_MULTI_AZ (3 brokers) | ≈$0.288 /h per broker | 630 |
| Application Load Balancer | 1 ALB, low traffic | $0.0225 /h + LCUs | 22 |
| NAT Gateway | 1, light egress | $0.045 /h + $0.045 /GB | 35 |
| Public IPv4 | ALB (2) + NAT EIP (1) | $0.005 /h each | 11 |
| CloudWatch Logs, alarms, SNS (+1 KMS key), Route 53, Secrets Manager, S3 | moderate log volume (~10 GB/mo) | various | 16 |
| **Total (minimum scale)** | | | **≈ 1,060** |

The broker is about 60% of the bill. Options, in order of impact:
- `mq_deployment_mode = "SINGLE_INSTANCE"`: about 210/month for the broker, total ≈ 640. You lose broker HA, but the transactional outbox means no data is lost: unsent work stays in Postgres and is re-published.
- A smaller broker instance type, if your region offers one for your engine version.
- Workers autoscale 2→10: each extra worker task (1 vCPU, 2 GB) adds about 36/month while it runs.

## Staging (`environments/staging`)

| Component | Configuration | ≈ USD / month |
|---|---|---|
| ECS Fargate | 6 services at minimum (2.5 vCPU, 5.5 GB total) | 92 |
| RDS | db.t4g.micro, single-AZ, 20 GB gp3 | 14 |
| ElastiCache | cache.t4g.micro | 12 |
| Amazon MQ | mq.t3.micro, single instance | 25 |
| ALB + NAT + IPv4 | | 60 |
| Logs and misc | | 7 |
| **Total** | | **≈ 210** |

## Single-host alternative (`docker-compose.prod.yml`)

The whole stack runs on one VM. On a 4 vCPU / 8 GB instance (e.g. t4g.large ≈ $49/month, plus about 10/month of EBS), the total is about **$60/month**. It has no managed failover: availability depends on that host and on the backup/restore runbook. It is the recommended starting point until load or uptime requirements justify the managed stack.

## Not estimated
Data transfer beyond light usage, SES email volume, the cost of outbound check traffic at scale, and
anything created outside this Terraform.
