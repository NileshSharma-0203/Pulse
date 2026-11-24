# Pulse PostgreSQL 16 (same major version as before: no data migration required).
# Hardening on top of the official image:
#  * apk upgrade pulls Alpine security fixes published after the upstream image was built
#    (e.g. libxml2 CVE-2026-86144). Set APK_UPGRADE=false only where the Alpine CDN is unreachable.
#  * gosu is removed: it is only used when the entrypoint starts as root, and its embedded Go
#    runtime accounted for 26 HIGH/CRITICAL findings. The container runs as the postgres user.
ARG POSTGRES_IMAGE=docker.io/library/postgres:16-alpine@sha256:f2f98726820d0342055351c6e9d36e705f5bfffb3dd53ff556325114b08afb6d
FROM ${POSTGRES_IMAGE}
ARG APK_UPGRADE=true
RUN if [ "$APK_UPGRADE" = "true" ]; then apk upgrade --no-cache; fi \
 && rm -f /usr/local/bin/gosu \
 && mkdir -p /var/run/postgresql && chown postgres:postgres /var/run/postgresql
USER postgres
