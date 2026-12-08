#!/usr/bin/env bash
# Operate from an approved repository checkout on the dedicated staging VM.
set -euo pipefail
cd "$(dirname "$0")/../.."
config=/etc/ecommerce-staging/release.env
compose=(docker compose --env-file "$config" -f docker-compose.staging.yml)
images=$("${compose[@]}" config --images)
while IFS= read -r ref; do
    case "$ref" in mariadb:11.4|redis:7.2-alpine) continue ;; esac
    [[ $ref =~ @sha256:[a-f0-9]{64}$ ]] || { echo 'Missing image digest' >&2; exit 1; }
done <<< "$images"
"${compose[@]}" pull
"${compose[@]}" up -d --wait --wait-timeout 600
curl --fail --silent --show-error http://127.0.0.1:18080/actuator/health
