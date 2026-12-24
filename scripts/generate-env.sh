#!/usr/bin/env bash
#
# Writes .env in the current directory from its .env.example, with throwaway secrets for a CI run.
#
#   scripts/generate-env.sh
#
# Hex keeps the values URL-safe: the broker and store credentials are placed in URLs.
# Overwrites an existing .env. Exits non-zero when a change-me placeholder is left. Needs openssl.

set -euo pipefail

cp .env.example .env
for key in JWT_SECRET POSTGRES_PASSWORD RABBITMQ_DEFAULT_PASS \
           PROVIDER_RABBITMQ_PASS FETCH_RABBITMQ_PASS MINIO_ROOT_PASSWORD \
           BACKEND_S3_SECRET_KEY WORKER_S3_SECRET_KEY PROVIDER_S3_SECRET_KEY \
           FETCH_S3_SECRET_KEY \
           GF_SECURITY_ADMIN_PASSWORD POSTGRES_EXPORTER_PASSWORD; do
  sed -i "s|^$key=.*|$key=$(openssl rand -hex 24)|" .env
done
sed -i "s|^FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_K1=.*|FLOWCORTEX_CONNECTORS_ENCRYPTION_KEYS_K1=$(openssl rand -base64 32)|" .env
sed -i "s|^FLOWCORTEX_AUTH_TOTP_KEYS_K1=.*|FLOWCORTEX_AUTH_TOTP_KEYS_K1=$(openssl rand -base64 32)|" .env
# No CI run asks a model for text: leave the 5 GB local model server out.
sed -i "s|^COMPOSE_PROFILES=.*|COMPOSE_PROFILES=|; s|^OLLAMA_BASE_URL=.*|OLLAMA_BASE_URL=|" .env
if grep -nE '^[A-Z0-9_]+=change-me' .env; then
  echo "::error::.env still holds a change-me placeholder"
  exit 1
fi
