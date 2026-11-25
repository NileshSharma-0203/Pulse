# The complete Pulse environment: network, data stores, ALB + TLS + DNS, ECS services,
# secrets, autoscaling and alarms. Environments differ only in the variables they pass.
terraform {
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 5.80" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }
}

data "aws_region" "current" {}
data "aws_caller_identity" "current" {}

locals {
  name           = "pulse-${var.environment}"
  registry       = "${data.aws_caller_identity.current.account_id}.dkr.ecr.${data.aws_region.current.name}.amazonaws.com"
  backend_image  = "${local.registry}/pulse-server:${var.image_tag}"
  frontend_image = "${local.registry}/pulse-frontend:${var.image_tag}"
  public_url     = "https://${var.domain_name}"
}

module "network" {
  source             = "../network"
  name               = local.name
  cidr               = var.vpc_cidr
  az_count           = 2
  single_nat_gateway = var.environment != "production"
}

# ── Security groups ──
resource "aws_security_group" "alb" {
  name        = "${local.name}-alb"
  description = "Public HTTPS"
  vpc_id      = module.network.vpc_id
  ingress {
    from_port        = 443
    to_port          = 443
    protocol         = "tcp"
    cidr_blocks      = ["0.0.0.0/0"]
    ipv6_cidr_blocks = ["::/0"]
  }
  ingress {
    from_port        = 80
    to_port          = 80
    protocol         = "tcp"
    cidr_blocks      = ["0.0.0.0/0"]
    ipv6_cidr_blocks = ["::/0"]
  }
  egress {
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = [var.vpc_cidr]
  }
}

resource "aws_security_group" "app" {
  name        = "${local.name}-app"
  description = "Pulse tasks"
  vpc_id      = module.network.vpc_id
  ingress {
    description     = "From ALB"
    from_port       = 3000
    to_port         = 8080
    protocol        = "tcp"
    security_groups = [aws_security_group.alb.id]
  }
  ingress {
    description = "Frontend to API and Prometheus scraping inside the VPC"
    from_port   = 8080
    to_port     = 8080
    protocol    = "tcp"
    self        = true
  }
  egress {
    description = "Outbound for health checks, AWS APIs and data stores"
    from_port   = 0
    to_port     = 0
    protocol    = "-1"
    cidr_blocks = ["0.0.0.0/0"]
  }
}

resource "aws_security_group" "execution" {
  name        = "${local.name}-execution"
  description = "Worker and notifier: no unsolicited inbound connections"
  vpc_id      = module.network.vpc_id
  egress {
    protocol    = "tcp"
    from_port   = 1
    to_port     = 65535
    cidr_blocks = ["0.0.0.0/0"]
  }
}

module "data" {
  source                      = "../data"
  name                        = local.name
  vpc_id                      = module.network.vpc_id
  subnet_ids                  = module.network.private_subnet_ids
  app_security_group_id       = aws_security_group.app.id
  execution_security_group_id = aws_security_group.execution.id
  db_instance_class           = var.db_instance_class
  db_allocated_storage        = var.db_allocated_storage
  db_multi_az                 = var.environment == "production"
  db_backup_retention_days    = var.environment == "production" ? 14 : 3
  redis_node_type             = var.redis_node_type
  mq_instance_type            = var.mq_instance_type
  mq_deployment_mode          = var.environment == "production" ? "CLUSTER_MULTI_AZ" : "SINGLE_INSTANCE"
  deletion_protection         = var.environment == "production"
}

# ── Secrets ──
resource "random_password" "jwt" {
  length  = 64
  special = false
}

resource "random_bytes" "encryption_key" {
  length = 32
}

resource "aws_secretsmanager_secret" "app" {
  name                    = "${local.name}/app"
  recovery_window_in_days = var.environment == "production" ? 30 : 0
}

resource "aws_secretsmanager_secret_version" "app" {
  secret_id = aws_secretsmanager_secret.app.id
  secret_string = jsonencode({
    JWT_SECRET           = random_password.jwt.result
    ENCRYPTION_KEY       = random_bytes.encryption_key.base64
    REDIS_URL            = module.data.redis_url
    RABBITMQ_PASSWORD    = module.data.mq_password
    SMTP_USERNAME        = var.smtp_username
    SMTP_PASSWORD        = var.smtp_password
    GOOGLE_CLIENT_SECRET = var.google_client_secret
    GITHUB_CLIENT_SECRET = var.github_client_secret
  })
  lifecycle {
    ignore_changes = [secret_string] # rotate in Secrets Manager without Terraform drift
  }
}

# ── IAM ──
data "aws_iam_policy_document" "ecs_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "execution" {
  name               = "${local.name}-task-execution"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "execution_secrets" {
  role = aws_iam_role.execution.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["secretsmanager:GetSecretValue"]
      Resource = [aws_secretsmanager_secret.app.arn, module.data.db_master_secret_arn]
    }]
  })
}

resource "aws_iam_role" "task" {
  name               = "${local.name}-task"
  assume_role_policy = data.aws_iam_policy_document.ecs_assume.json
}

resource "aws_iam_role_policy" "task" {
  role = aws_iam_role.task.id
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["s3:GetObject", "s3:PutObject"]
      Resource = ["${aws_s3_bucket.assets.arn}/*"]
    }]
  })
}

# ── S3 (branding assets, exports) ──
resource "aws_s3_bucket" "assets" {
  bucket_prefix = "${local.name}-assets-"
}

resource "aws_s3_bucket_public_access_block" "assets" {
  bucket                  = aws_s3_bucket.assets.id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_server_side_encryption_configuration" "assets" {
  bucket = aws_s3_bucket.assets.id
  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

# ── TLS, DNS, ALB ──
data "aws_route53_zone" "this" {
  name = var.route53_zone
}

resource "aws_acm_certificate" "this" {
  domain_name       = var.domain_name
  validation_method = "DNS"
  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_route53_record" "validation" {
  for_each = { for o in aws_acm_certificate.this.domain_validation_options : o.domain_name => o }
  zone_id  = data.aws_route53_zone.this.zone_id
  name     = each.value.resource_record_name
  type     = each.value.resource_record_type
  records  = [each.value.resource_record_value]
  ttl      = 60
}

resource "aws_acm_certificate_validation" "this" {
  certificate_arn         = aws_acm_certificate.this.arn
  validation_record_fqdns = [for r in aws_route53_record.validation : r.fqdn]
}

resource "aws_lb" "this" {
  name                       = local.name
  load_balancer_type         = "application"
  subnets                    = module.network.public_subnet_ids
  security_groups            = [aws_security_group.alb.id]
  idle_timeout               = 120 # SSE connections send a heartbeat every 25 s
  drop_invalid_header_fields = true
  enable_deletion_protection = var.environment == "production"
}

resource "aws_lb_target_group" "api" {
  name        = "${local.name}-api"
  port        = 8080
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = module.network.vpc_id
  health_check {
    path    = "/actuator/health/readiness"
    matcher = "200"
  }
  deregistration_delay = 30
}

resource "aws_lb_target_group" "frontend" {
  name        = "${local.name}-web"
  port        = 3000
  protocol    = "HTTP"
  target_type = "ip"
  vpc_id      = module.network.vpc_id
  health_check {
    path    = "/"
    matcher = "200"
  }
  deregistration_delay = 15
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.this.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "redirect"
    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.this.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = aws_acm_certificate_validation.this.certificate_arn
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.frontend.arn
  }
}

resource "aws_lb_listener_rule" "block_actuator" {
  listener_arn = aws_lb_listener.https.arn
  priority     = 5
  condition {
    path_pattern {
      values = ["/actuator/*"]
    }
  }
  action {
    type = "fixed-response"
    fixed_response {
      content_type = "text/plain"
      status_code  = "404"
      message_body = "Not found"
    }
  }
}

resource "aws_lb_listener_rule" "api" {
  listener_arn = aws_lb_listener.https.arn
  priority     = 10
  condition {
    path_pattern {
      values = ["/api/*"]
    }
  }
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.api.arn
  }
}

resource "aws_route53_record" "app" {
  zone_id = data.aws_route53_zone.this.zone_id
  name    = var.domain_name
  type    = "A"
  alias {
    name                   = aws_lb.this.dns_name
    zone_id                = aws_lb.this.zone_id
    evaluate_target_health = true
  }
}

# ── ECS ──
resource "aws_ecs_cluster" "this" {
  name = local.name
  setting {
    name  = "containerInsights"
    value = "enabled"
  }
}

resource "aws_service_discovery_private_dns_namespace" "this" {
  name = "${local.name}.internal"
  vpc  = module.network.vpc_id
}

locals {
  backend_env = {
    PULSE_ENV         = var.environment
    DATABASE_URL      = "jdbc:postgresql://${module.data.db_endpoint}:5432/pulse?sslmode=require"
    DATABASE_USERNAME = "pulse"
    RABBITMQ_HOST     = module.data.mq_host
    RABBITMQ_PORT     = "5671"
    RABBITMQ_SSL      = "true"
    RABBITMQ_USERNAME = "pulse"
    PUBLIC_BASE_URL   = local.public_url
    ALLOWED_ORIGINS   = local.public_url
    COOKIE_SECURE     = "true"
    DEFAULT_PLAN      = var.default_plan
    SMTP_HOST         = var.smtp_host
    SMTP_PORT         = "587"
    SMTP_AUTH         = "true"
    SMTP_STARTTLS     = "true"
    MAIL_FROM         = var.mail_from
    MONITORING_REGION = data.aws_region.current.name
    GOOGLE_CLIENT_ID  = var.google_client_id
    GITHUB_CLIENT_ID  = var.github_client_id
    LOG_FORMAT        = "ecs"
    TRACING_ENABLED   = "false"
  }
  backend_secrets = {
    DATABASE_PASSWORD    = "${module.data.db_master_secret_arn}:password::"
    JWT_SECRET           = "${aws_secretsmanager_secret.app.arn}:JWT_SECRET::"
    ENCRYPTION_KEY       = "${aws_secretsmanager_secret.app.arn}:ENCRYPTION_KEY::"
    REDIS_URL            = "${aws_secretsmanager_secret.app.arn}:REDIS_URL::"
    RABBITMQ_PASSWORD    = "${aws_secretsmanager_secret.app.arn}:RABBITMQ_PASSWORD::"
    SMTP_USERNAME        = "${aws_secretsmanager_secret.app.arn}:SMTP_USERNAME::"
    SMTP_PASSWORD        = "${aws_secretsmanager_secret.app.arn}:SMTP_PASSWORD::"
    GOOGLE_CLIENT_SECRET = "${aws_secretsmanager_secret.app.arn}:GOOGLE_CLIENT_SECRET::"
    GITHUB_CLIENT_SECRET = "${aws_secretsmanager_secret.app.arn}:GITHUB_CLIENT_SECRET::"
  }
  # DB connection budget at maximum scale = sum(max tasks x pool). Production: 6x10 + 5 + 10x8 + 3x8 + 2x5 = 179;
  # staging: 3x10 + 5 + 2x8 + 3x8 + 2x5 = 85. Keep it below the RDS instance's max_connections
  # (memory-based default; db.t4g.micro is the tightest) when changing counts or pools.
  services = {
    api       = { roles = "api", pool = 10, cpu = var.api_cpu, memory = var.api_memory, count = var.api_count, max = var.api_count * 3, tg = aws_lb_target_group.api.arn, flyway = "true" }
    scheduler = { roles = "scheduler,maintenance", pool = 5, cpu = 512, memory = 1024, count = 1, max = 1, tg = null, flyway = "false" }
    worker    = { roles = "worker", pool = 8, cpu = var.worker_cpu, memory = var.worker_memory, count = var.worker_min, max = var.worker_max, tg = null, flyway = "false" }
    incident  = { roles = "incident", pool = 8, cpu = 512, memory = 1024, count = 1, max = 3, tg = null, flyway = "false" }
    notifier  = { roles = "notifier", pool = 5, cpu = 256, memory = 1024, count = 1, max = 2, tg = null, flyway = "false" }
  }
}

module "backend_services" {
  source             = "../ecs-service"
  for_each           = local.services
  name               = "${local.name}-${each.key}"
  cluster_id         = aws_ecs_cluster.this.id
  cluster_name       = aws_ecs_cluster.this.name
  image              = local.backend_image
  cpu                = each.value.cpu
  memory             = each.value.memory
  desired_count      = each.value.count
  min_count          = each.value.count
  max_count          = each.value.max
  scale_on_cpu       = each.value.max > each.value.count ? 60 : 0
  environment        = merge(local.backend_env, { PULSE_ROLES = each.value.roles, FLYWAY_ENABLED = each.value.flyway, DATABASE_POOL_SIZE = tostring(each.value.pool) })
  secrets            = local.backend_secrets
  subnet_ids         = contains(["worker", "notifier"], each.key) ? module.network.execution_subnet_ids : module.network.private_subnet_ids
  security_group_ids = [contains(["worker", "notifier"], each.key) ? aws_security_group.execution.id : aws_security_group.app.id]
  execution_role_arn = aws_iam_role.execution.arn
  task_role_arn      = aws_iam_role.task.arn
  target_group_arn   = each.value.tg
  region             = data.aws_region.current.name
  stop_timeout       = each.key == "worker" ? 60 : 30
  log_retention_days = var.environment == "production" ? 90 : 14
}

module "frontend" {
  source             = "../ecs-service"
  name               = "${local.name}-frontend"
  cluster_id         = aws_ecs_cluster.this.id
  cluster_name       = aws_ecs_cluster.this.name
  image              = local.frontend_image
  cpu                = 256
  memory             = 512
  desired_count      = var.api_count
  min_count          = var.api_count
  max_count          = var.api_count * 3
  scale_on_cpu       = 60
  container_port     = 3000
  health_check_path  = "/"
  environment        = { BACKEND_URL = "https://${var.domain_name}" }
  subnet_ids         = module.network.private_subnet_ids
  security_group_ids = [aws_security_group.app.id]
  execution_role_arn = aws_iam_role.execution.arn
  task_role_arn      = aws_iam_role.task.arn
  target_group_arn   = aws_lb_target_group.frontend.arn
  region             = data.aws_region.current.name
}

# Workers scale on RabbitMQ queue depth (the real backlog signal), not just CPU.
resource "aws_appautoscaling_policy" "worker_queue_depth" {
  count              = var.worker_max > var.worker_min ? 1 : 0
  name               = "${local.name}-worker-queue-depth"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = "ecs"
  resource_id        = module.backend_services["worker"].autoscaling_resource_id
  scalable_dimension = "ecs:service:DesiredCount"
  target_tracking_scaling_policy_configuration {
    target_value       = var.worker_target_queue_depth
    scale_in_cooldown  = 300
    scale_out_cooldown = 60
    customized_metric_specification {
      metric_name = "MessageCount"
      namespace   = "AWS/AmazonMQ"
      statistic   = "Average"
      dimensions {
        name  = "Broker"
        value = local.name
      }
      dimensions {
        name  = "VirtualHost"
        value = "/"
      }
      dimensions {
        name  = "Queue"
        value = "monitor.execution.queue"
      }
    }
  }
}

# ── Alarms ──
# Alarm topic encrypted at rest. A customer-managed key is required: CloudWatch alarms cannot publish
# to a topic encrypted with the AWS-managed alias/aws/sns key (alarms would fail silently).
resource "aws_kms_key" "alerts" {
  description             = "${local.name} alarm notifications (SNS)"
  enable_key_rotation     = true
  deletion_window_in_days = 30
  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "AccountAdmin"
        Effect    = "Allow"
        Principal = { AWS = "arn:aws:iam::${data.aws_caller_identity.current.account_id}:root" }
        Action    = "kms:*"
        Resource  = "*"
      },
      {
        Sid       = "CloudWatchAlarmsPublish"
        Effect    = "Allow"
        Principal = { Service = "cloudwatch.amazonaws.com" }
        Action    = ["kms:Decrypt", "kms:GenerateDataKey*"]
        Resource  = "*"
      }
    ]
  })
}

resource "aws_sns_topic" "alerts" {
  name              = "${local.name}-alerts"
  kms_master_key_id = aws_kms_key.alerts.arn
}

resource "aws_sns_topic_subscription" "email" {
  count     = var.alert_email == "" ? 0 : 1
  topic_arn = aws_sns_topic.alerts.arn
  protocol  = "email"
  endpoint  = var.alert_email
}

resource "aws_cloudwatch_metric_alarm" "alb_5xx" {
  alarm_name          = "${local.name}-alb-5xx"
  namespace           = "AWS/ApplicationELB"
  metric_name         = "HTTPCode_Target_5XX_Count"
  dimensions          = { LoadBalancer = aws_lb.this.arn_suffix }
  statistic           = "Sum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 25
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [aws_sns_topic.alerts.arn]
}

resource "aws_cloudwatch_metric_alarm" "queue_backlog" {
  alarm_name          = "${local.name}-check-queue-backlog"
  namespace           = "AWS/AmazonMQ"
  metric_name         = "MessageCount"
  dimensions          = { Broker = local.name, VirtualHost = "/", Queue = "monitor.execution.queue" }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 2
  threshold           = 5000
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = [aws_sns_topic.alerts.arn]
}

resource "aws_cloudwatch_metric_alarm" "dead_letters" {
  alarm_name          = "${local.name}-dead-letters"
  namespace           = "AWS/AmazonMQ"
  metric_name         = "MessageCount"
  dimensions          = { Broker = local.name, VirtualHost = "/", Queue = "notification.dead-letter.queue" }
  statistic           = "Maximum"
  period              = 300
  evaluation_periods  = 1
  threshold           = 0
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = [aws_sns_topic.alerts.arn]
}

resource "aws_cloudwatch_metric_alarm" "db_cpu" {
  alarm_name          = "${local.name}-db-cpu"
  namespace           = "AWS/RDS"
  metric_name         = "CPUUtilization"
  dimensions          = { DBInstanceIdentifier = local.name }
  statistic           = "Average"
  period              = 300
  evaluation_periods  = 3
  threshold           = 80
  comparison_operator = "GreaterThanThreshold"
  alarm_actions       = [aws_sns_topic.alerts.arn]
}
