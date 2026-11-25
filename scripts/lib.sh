# Shared helpers for Pulse scripts (sourced, not executed).
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
# PULSE_TARGET=dev (docker-compose.yml + .env) | prod (docker-compose.prod.yml + .env.production)
PULSE_TARGET="${PULSE_TARGET:-dev}"
if [[ "$PULSE_TARGET" == prod ]]; then
  COMPOSE_FILE_ARG=(-f docker-compose.prod.yml --env-file .env.production); ENV_FILE=.env.production
else
  COMPOSE_FILE_ARG=(-f docker-compose.yml); ENV_FILE=.env
fi
compose() { docker compose "${COMPOSE_FILE_ARG[@]}" "$@"; }
log()  { printf '\033[1;36m==>\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33mWARN\033[0m %s\n' "$*" >&2; }
die()  { printf '\033[1;31mFAIL\033[0m %s\n' "$*" >&2; exit 1; }
need() { command -v "$1" >/dev/null || die "missing prerequisite: $1"; }
# Value of KEY in the env file: last assignment wins; inline " # comments", surrounding blanks and quotes removed.
env_get() { grep -E "^$1=" "$ENV_FILE" 2>/dev/null | tail -1 | cut -d= -f2- | sed -E 's/[[:space:]]+#.*$//; s/^[[:space:]]+//; s/[[:space:]]+$//; s/^"(.*)"$/\1/'"; s/^'(.*)'\$/\\1/"; }
# Compose project (volume prefix): COMPOSE_PROJECT_NAME from the env file wins over the name: in the compose file.
project() { local p; p=$(env_get COMPOSE_PROJECT_NAME); [[ -n "$p" ]] && echo "$p" || { [[ "$PULSE_TARGET" == prod ]] && echo pulse-prod || echo pulse; }; }
# Portable SHA-256 (GNU coreutils on Linux, shasum on macOS). Same file format, so -c works with either.
sha256() { if command -v sha256sum >/dev/null; then sha256sum "$@"; else shasum -a 256 "$@"; fi; }
