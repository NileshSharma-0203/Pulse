#!/usr/bin/env bash
# Usage: deploy-ecs.sh <env> <image-tag>   |   deploy-ecs.sh <env> --rollback
# Registers new task definition revisions with the given image tag and rolls every Pulse
# service. ECS deployment circuit breakers (configured in Terraform) roll back automatically
# if new tasks fail health checks; --rollback re-deploys the previous revision explicitly.
set -euo pipefail
ENV="$1"; TAG="${2:-}"
CLUSTER="pulse-${ENV}"
SERVICES=(api scheduler worker incident notifier frontend)

if [[ "$TAG" == "--rollback" ]]; then
  for svc in "${SERVICES[@]}"; do
    family="pulse-${ENV}-${svc}"
    prev=$(aws ecs list-task-definitions --family-prefix "$family" --sort DESC --max-items 2 --query 'taskDefinitionArns[1]' --output text)
    echo "Rolling back $svc to $prev"
    aws ecs update-service --cluster "$CLUSTER" --service "$family" --task-definition "$prev" >/dev/null
  done
  aws ecs wait services-stable --cluster "$CLUSTER" --services $(printf "pulse-${ENV}-%s " "${SERVICES[@]}")
  exit 0
fi

REGISTRY=$(aws sts get-caller-identity --query Account --output text).dkr.ecr.${AWS_REGION:-us-east-1}.amazonaws.com
for svc in "${SERVICES[@]}"; do
  family="pulse-${ENV}-${svc}"
  repo=$([[ "$svc" == "frontend" ]] && echo pulse-frontend || echo pulse-server)
  current=$(aws ecs describe-task-definition --task-definition "$family" --query taskDefinition)
  new=$(echo "$current" | jq --arg img "${REGISTRY}/${repo}:${TAG}" '
    .containerDefinitions[0].image = $img
    | del(.taskDefinitionArn, .revision, .status, .requiresAttributes, .compatibilities, .registeredAt, .registeredBy)')
  arn=$(aws ecs register-task-definition --cli-input-json "$new" --query taskDefinition.taskDefinitionArn --output text)
  echo "Deploying $svc → $arn"
  aws ecs update-service --cluster "$CLUSTER" --service "$family" --task-definition "$arn" >/dev/null
done
# API runs Flyway migrations on start; migrations must be backward compatible (expand/contract).
aws ecs wait services-stable --cluster "$CLUSTER" --services $(printf "pulse-${ENV}-%s " "${SERVICES[@]}")
echo "Deployment of ${TAG} to ${ENV} is stable."
