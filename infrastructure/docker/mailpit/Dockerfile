# DEVELOPMENT ONLY: catches outgoing email locally. Never part of the production stack.
# Remaining scanner findings are in mailpit's own Go dependencies (fixed only by upstream releases).
ARG MAILPIT_IMAGE=docker.io/axllent/mailpit:v1.34.0@sha256:23a2ef85bc50853ab3093645d1d64679afd8887e89da5e48a88940c172591a4e
FROM ${MAILPIT_IMAGE}
ARG APK_UPGRADE=true
USER root
RUN if [ "$APK_UPGRADE" = "true" ]; then apk upgrade --no-cache; fi
USER 1000:1000
