#!/usr/bin/env bash
# Creates the demo-only secrets and .env below /opt/projectum-demo. Starts nothing.
set -euo pipefail

readonly demo_root="/opt/projectum-demo"
readonly script_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

if [[ ! -d "${demo_root}/backend/.git" || ! -d "${demo_root}/frontend/.git" ]]; then
  echo "Refusing to continue: demo repositories must exist below ${demo_root}." >&2
  exit 1
fi
if [[ "${script_root}" != "${demo_root}/backend/deploy/demo" ]]; then
  echo "Refusing to continue outside the dedicated demo tree." >&2
  exit 1
fi

umask 077
install -d -m 0700 "${demo_root}/secrets"

# Fresh random values: never reuse production or staging secrets.
for spec in "postgres_password:36" "jwt_secret:64" "two_factor_secret:48" "demo_password:30"; do
  name="${spec%%:*}"
  bytes="${spec##*:}"
  if [[ ! -s "${demo_root}/secrets/${name}" ]]; then
    openssl rand -base64 "${bytes}" | tr -d '\n/+=' > "${demo_root}/secrets/${name}"
  fi
  chmod 0600 "${demo_root}/secrets/${name}"
done

if [[ ! -e "${demo_root}/.env" ]]; then
  install -m 0600 "${script_root}/.env.example" "${demo_root}/.env"
  echo "Created ${demo_root}/.env for demo.projectumall.com. Review it before startup."
else
  echo "Kept existing ${demo_root}/.env unchanged."
fi

echo "Demo secrets are ready in ${demo_root}/secrets. No containers were started."
echo "Demo account password (all fictional accounts): ${demo_root}/secrets/demo_password"
