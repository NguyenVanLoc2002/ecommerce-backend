#!/usr/bin/env bash
# Run as root on a dedicated Ubuntu ARM64 host, after installing Docker Engine
# and the Compose v2 plugin from Docker's signed Ubuntu repository.
set -euo pipefail
[[ $(id -u) == 0 && $(uname -m) == aarch64 ]]
docker compose version
systemctl enable --now docker
install -d -m 0700 /etc/ecommerce-staging /var/backups/ecommerce-staging
