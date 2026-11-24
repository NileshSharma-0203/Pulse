output "url" { value = local.public_url }
output "alb_dns_name" { value = aws_lb.this.dns_name }
output "cluster_name" { value = aws_ecs_cluster.this.name }
output "db_endpoint" { value = module.data.db_endpoint }
output "alerts_topic_arn" { value = aws_sns_topic.alerts.arn }
