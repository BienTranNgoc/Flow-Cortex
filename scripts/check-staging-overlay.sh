#!/usr/bin/env bash
#
# Staging overlay guard. The staging stack (compose.staging.yaml) runs beside the live one
# on the same host, so this resolves both compose models, services behind profiles included,
# and fails when:
#   1. a staging service with a build uses an image name the live stack uses (a staging
#      build would replace the live image);
#   2. a staging service publishes a host port (the live stack holds them);
#   3. the staging project name is not flow-cortex-staging;
#   4. a service other than caddy (live) or staging-edge (staging) is on the shared network;
#   5. a staging service has no oom_score_adj (the kernel must end staging before live).
# It also runs `caddy validate` on the Caddyfile of each stack.
#
# Exit status: 0 clean, 1 violation or invalid Caddyfile, 3 `docker compose config` failed.
#
# Needs bash, python3 and docker. Env: STAGING_CHECK_ROOT (directory holding the compose
# files and .env.example; default: the repository root).

set -uo pipefail

ROOT="${STAGING_CHECK_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"

# Required variables of the overlay, throwaway values only.
export SPRING_MAIL_HOST="${SPRING_MAIL_HOST:-smtp.staging-check.invalid}"
export SPRING_MAIL_PORT="${SPRING_MAIL_PORT:-587}"
export SPRING_MAIL_USERNAME="${SPRING_MAIL_USERNAME:-check}"
export SPRING_MAIL_PASSWORD="${SPRING_MAIL_PASSWORD:-check}"
export EGRESS_ACL_FILE="${EGRESS_ACL_FILE:-$ROOT/infra/egress-proxy/acl.yaml}"

live_domain=staging-check.invalid

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# model <name> <domain> <compose file>...
model() {
  local name="$1" domain="$2" args f
  shift 2
  args=(--project-directory "$ROOT" --env-file "$ROOT/.env.example" --profile '*')
  for f in "$@"; do args+=(-f "$ROOT/$f"); done
  if ! DOMAIN="$domain" docker compose "${args[@]}" config --format json >"$tmp/$name.json" 2>"$tmp/$name.err"; then
    echo "compose config failed: $*" >&2
    sed 's/^/  /' "$tmp/$name.err" >&2
    exit 3
  fi
}

model live "$live_domain" docker-compose.yml compose.aws.yaml
model staging "staging.$live_domain" docker-compose.yml compose.aws.yaml compose.staging.yaml

python3 - "$tmp" <<'PY' || exit 1
import json
import sys

EDGE = "flow-cortex-edge"


def load(name):
    with open(f"{sys.argv[1]}/{name}.json") as fh:
        return json.load(fh)


def on_edge(model):
    keys = {k for k, n in model["networks"].items() if n.get("name") == EDGE}
    return {name for name, svc in model["services"].items() if keys & set(svc.get("networks") or {})}


live, staging = load("live"), load("staging")
live_images = {svc.get("image") for svc in live["services"].values()} - {None}

violations = []
if staging["name"] != "flow-cortex-staging":
    violations.append(f"staging project name is {staging['name']}")
for name, svc in sorted(staging["services"].items()):
    if svc.get("build") and svc.get("image") in live_images:
        violations.append(f"{name}: builds {svc['image']}, an image name of the live stack")
    if svc.get("ports"):
        violations.append(f"{name}: publishes host ports")
    if not svc.get("oom_score_adj"):
        violations.append(f"{name}: no oom_score_adj")
for label, model, allowed in (("live", live, {"caddy"}), ("staging", staging, {"staging-edge"})):
    if on_edge(model) != allowed:
        violations.append(f"[{label}] on {EDGE}: {sorted(on_edge(model))}, expected {sorted(allowed)}")

if violations:
    print("staging overlay violations:")
    for v in violations:
        print(f"  {v}")
    sys.exit(1)
PY

# validate <model> <service> <domain> <Caddyfile>
validate() {
  local image
  image="$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["services"][sys.argv[2]]["image"])' "$tmp/$1.json" "$2")"
  if ! docker run --rm -e DOMAIN="$3" -v "$ROOT/infra/caddy/$4:/etc/caddy/Caddyfile:ro" "$image" \
    caddy validate --config /etc/caddy/Caddyfile --adapter caddyfile >"$tmp/caddy.log" 2>&1; then
    echo "caddy validate failed: infra/caddy/$4" >&2
    sed 's/^/  /' "$tmp/caddy.log" >&2
    exit 1
  fi
}

validate live caddy "$live_domain" Caddyfile
validate staging staging-edge "staging.$live_domain" Caddyfile.staging

echo "staging overlay: ok"
