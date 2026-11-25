#!/usr/bin/env bash
# Builds the release archive from git-tracked files only (env files, keys, node_modules, target/,
# backups and generated redis.conf can never be included), adds a git bundle with the full history,
# re-checks the archive for forbidden files, and writes a SHA-256 next to it.
#   scripts/package-release.sh pulse-v1.0.0-deployment-candidate [REF]
source "$(dirname "$0")/lib.sh"
need git; need zip; need unzip
name=${1:?usage: package-release.sh NAME [REF]}; ref=${2:-HEAD}
[[ -z "$(git status --porcelain)" ]] || die "working tree has uncommitted changes; commit first"
out="dist/$name.zip"; mkdir -p dist; rm -f "$out" "$out.sha256"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
git archive --format=tar --prefix=pulse/ "$ref" | tar -x -C "$tmp"
# Release lineage only: main plus the tags merged into it (superseded experimental refs stay local).
git bundle create "$tmp/pulse-history.bundle" main $(git tag --merged main) >/dev/null 2>&1
git rev-parse "$ref" > "$tmp/pulse/RELEASE_COMMIT"
(cd "$tmp" && zip -qr -X "$OLDPWD/$out" pulse pulse-history.bundle)
bad=$(unzip -Z1 "$out" | grep -E '(^|/)\.env$|(^|/)\.env\.production$|\.pem$|\.key$|\.p12$|\.jks$|(^|/)node_modules/|(^|/)target/|(^|/)backups/|redis/redis\.conf$|\.dump$|\.tfstate' || true)
[[ -z "$bad" ]] || die "forbidden files in archive: $bad"
(cd dist && sha256 "$name.zip" > "$name.zip.sha256")
log "$out ($(du -h "$out" | cut -f1)), $(unzip -Z1 "$out" | wc -l | tr -d ' ') entries, sha256 $(cut -d' ' -f1 "$out.sha256")"
