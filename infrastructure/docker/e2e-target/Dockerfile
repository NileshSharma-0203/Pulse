# DEVELOPMENT/TEST ONLY: a controlled HTTP endpoint that local monitors may check.
# busybox httpd replaces nginx:1.27 (70 HIGH/CRITICAL findings). Note: Trivy cannot inventory
# busybox's statically linked binary, so a clean scan here means "not analysable", not "verified clean".
ARG BUSYBOX_IMAGE=docker.io/library/busybox:1.37@sha256:a7dbc319b1438115a207e11930dc4bb3e643dcb3ec0bdd694bb36cd8fad289ec
FROM ${BUSYBOX_IMAGE}
COPY --chown=0:0 www /www
USER 65534:65534
EXPOSE 8080
HEALTHCHECK --interval=10s --timeout=2s CMD wget -qO- http://127.0.0.1:8080/health >/dev/null || exit 1
CMD ["httpd", "-f", "-p", "8080", "-h", "/www"]
