variable "environment" { type = string }
variable "image_tag" {
  description = "Initial image tag; subsequent deploys are rolled by CI (scripts/deploy-ecs.sh)"
  type        = string
}
variable "domain_name" { type = string }
variable "route53_zone" { type = string }
variable "vpc_cidr" { type = string }
variable "db_instance_class" { type = string }
variable "db_allocated_storage" { type = number }
variable "redis_node_type" { type = string }
variable "mq_instance_type" { type = string }
variable "api_cpu" { type = number }
variable "api_memory" { type = number }
variable "api_count" { type = number }
variable "worker_cpu" { type = number }
variable "worker_memory" { type = number }
variable "worker_min" { type = number }
variable "worker_max" { type = number }
variable "worker_target_queue_depth" {
  type    = number
  default = 200
}
variable "default_plan" {
  type    = string
  default = "FREE"
}
variable "smtp_host" { type = string }
variable "smtp_username" {
  type      = string
  sensitive = true
}
variable "smtp_password" {
  type      = string
  sensitive = true
}
variable "mail_from" { type = string }
variable "google_client_id" {
  type    = string
  default = ""
}
variable "google_client_secret" {
  type      = string
  default   = ""
  sensitive = true
}
variable "github_client_id" {
  type    = string
  default = ""
}
variable "github_client_secret" {
  type      = string
  default   = ""
  sensitive = true
}
variable "alert_email" {
  type    = string
  default = ""
}
