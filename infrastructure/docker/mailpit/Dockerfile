# DEVELOPMENT ONLY: catches outgoing email locally. Never part of the production stack.
# Remaining scanner findings are in mailpit's own Go dependencies (fixed only by upstream releases).
ARG MAILPIT_IMAGE=docker.io/axllent/mailpit:v1.29@sha256:757f22b56c1da03570afdb3d259effe5091018008a81bbedc8158cee7e16fdbc
FROM ${MAILPIT_IMAGE}
ARG APK_UPGRADE=true
USER root
RUN if [ "$APK_UPGRADE" = "true" ]; then apk upgrade --no-cache; fi
USER 1000:1000
