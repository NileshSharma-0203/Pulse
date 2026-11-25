#!/usr/bin/env bash
# Security gates. Writes reports to security-reports/<timestamp>/. Fails (exit 1) on any unexcepted
# HIGH/CRITICAL finding in production images or application dependencies.
#   Requires: trivy (or Docker, which runs aquasec/trivy), npm, mvn; optional gitleaks.
#   NVD_API_KEY (env) speeds up OWASP Dependency-Check considerably.
source "$(dirname "$0")/lib.sh"
VERSION=${PULSE_VERSION:-$(env_get PULSE_VERSION || echo local)}; VERSION=${VERSION:-local}
out="security-reports/$(date -u +%Y%m%dT%H%M%SZ)"; mkdir -p "$out"
if command -v trivy >/dev/null; then T=(trivy); else T=(docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$ROOT:/src:ro" -v "$ROOT/$out:/out" -v "${HOME}/.cache/trivy:/root/.cache/trivy" docker.io/aquasec/trivy:0.67.2); fi
O() { command -v trivy >/dev/null && echo "$out" || echo /out; }; S() { command -v trivy >/dev/null && echo "$ROOT" || echo /src; }
fail=0
PROD_IMAGES=(pulse-server:$VERSION pulse-frontend:$VERSION pulse-postgres:16-hardened
  docker.io/library/redis:7-alpine@sha256:7f7d30b7fdd09467bac58198a1f166dd69789d348d4fe859cccb20e0cf287fbe
  docker.io/library/rabbitmq:4.2-management-alpine@sha256:8639420fa83139a4dda18e210aa524ed69e918924a5f4ad183150b5a59a95c57
  docker.io/library/caddy:2-alpine@sha256:003a97808e781aa9f7e75cc2f43d34d461099031faf5e20faefb9f61126836f0)
DEV_IMAGES=(pulse-mailpit:dev pulse-e2e-target:local)
for img in "${PROD_IMAGES[@]}" "${DEV_IMAGES[@]}"; do
  f=$(echo "$img" | sed 's|.*/||; s|[:@]|_|g' | cut -c1-60)
  log "trivy image $img"
  "${T[@]}" image --scanners vuln,secret --severity HIGH,CRITICAL --ignorefile "$(S)/.trivyignore.yaml" -f table -o "$(O)/$f.txt" "$img" || true
  "${T[@]}" image --format cyclonedx -o "$(O)/$f.sbom.cdx.json" "$img" >/dev/null 2>&1 || warn "SBOM failed for $img"
  if [[ " ${PROD_IMAGES[*]} " == *" $img "* ]]; then
    "${T[@]}" image --scanners vuln --severity HIGH,CRITICAL --ignorefile "$(S)/.trivyignore.yaml" --exit-code 1 -q "$img" >/dev/null || { warn "unexcepted HIGH/CRITICAL in production image $img"; fail=1; }
  fi
done
log "trivy config (Dockerfiles, compose, Terraform)"
"${T[@]}" config --severity HIGH,CRITICAL -o "$(O)/config.txt" "$(S)" || true
log "trivy filesystem secret scan"
"${T[@]}" fs --scanners secret --skip-dirs node_modules,target,.git -o "$(O)/secrets.txt" "$(S)" || true
command -v gitleaks >/dev/null && { gitleaks dir . --no-banner -c .gitleaks.toml --redact > "$out/gitleaks.txt" 2>&1 || { warn "gitleaks findings"; fail=1; }; }
log "npm audit (runtime dependencies)"
(cd frontend && npm audit --omit=dev --audit-level=high > "../$out/npm-audit.txt") || { warn "npm audit high findings"; fail=1; }
log "OWASP Dependency-Check (CVSS >= 7 fails)"
nvd=(); if [[ -n "${NVD_API_KEY:-}" ]]; then nvd=(-DnvdApiKey="$NVD_API_KEY"); else warn "NVD_API_KEY not set: the NVD download is very slow without it"; fi
(cd backend && mvn -B -q org.owasp:dependency-check-maven:13.0.0:check ${nvd[@]+"${nvd[@]}"} -DfailBuildOnCVSS=7 \
   -DsuppressionFile=dependency-check-suppressions.xml -Dformat=ALL -Dodc.outputDirectory="$ROOT/$out/owasp") || { warn "OWASP findings >= 7 (or the check could not run)"; fail=1; }
log "reports in $out"; (( fail == 0 )) || die "security gate failed"
