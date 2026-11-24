terraform {
  required_version = ">= 1.9"
  required_providers {
    aws    = { source = "hashicorp/aws", version = "~> 5.80" }
    random = { source = "hashicorp/random", version = "~> 3.6" }
  }
  backend "s3" {
    bucket         = "CHANGE-ME-pulse-terraform-state"
    key            = "staging/terraform.tfstate"
    region         = "us-east-1"
    dynamodb_table = "pulse-terraform-locks"
    encrypt        = true
  }
}

provider "aws" {
  region = "us-east-1"
  default_tags {
    tags = { Project = "pulse", Environment = "staging", ManagedBy = "terraform" }
  }
}

variable "image_tag" { type = string }
variable "smtp_username" {
  type      = string
  sensitive = true
}
variable "smtp_password" {
  type      = string
  sensitive = true
}
variable "google_client_secret" {
  type      = string
  default   = ""
  sensitive = true
}
variable "github_client_secret" {
  type      = string
  default   = ""
  sensitive = true
}

module "pulse" {
  source               = "../../modules/platform"
  environment          = "staging"
  image_tag            = var.image_tag
  domain_name          = "staging.pulse.example.com"
  route53_zone         = "example.com"
  vpc_cidr             = "10.20.0.0/16"
  db_instance_class    = "db.t4g.micro"
  db_allocated_storage = 20
  redis_node_type      = "cache.t4g.micro"
  mq_instance_type     = "mq.t3.micro"
  api_cpu              = 512
  api_memory           = 1024
  api_count            = 1
  worker_cpu           = 512
  worker_memory        = 1024
  worker_min           = 1
  worker_max           = 2
  smtp_host            = "email-smtp.us-east-1.amazonaws.com"
  smtp_username        = var.smtp_username
  smtp_password        = var.smtp_password
  mail_from            = "Pulse <alerts@example.com>"
  google_client_secret = var.google_client_secret
  github_client_secret = var.github_client_secret
  alert_email          = "oncall@example.com"
}

output "url" { value = module.pulse.url }
output "cluster" { value = module.pulse.cluster_name }
