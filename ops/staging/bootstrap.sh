#!/usr/bin/env bash
# Dedicated newly approved Ubuntu 24.04 ARM64 VM.
set -euo pipefail
[[ $(id -u) == 0 && $(uname -m) == aarch64 ]]
source /etc/os-release
[[ $ID == ubuntu && $VERSION_ID == 24.04 ]]
packages=(age)
if ! command -v docker >/dev/null; then
  packages+=(docker.io docker-compose-v2)
elif ! docker compose version >/dev/null; then
  echo 'Install Compose v2 from the repository supplying the existing Docker Engine.' >&2
  exit 1
fi
missing=()
for package in "${packages[@]}"; do
  if [[ $(dpkg-query -W -f='${db:Status-Status}' "$package" 2>/dev/null || true) != installed ]]; then
    missing+=("$package")
  fi
done
if (( ${#missing[@]} )); then
  apt-get update
  DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends "${missing[@]}"
fi
docker compose version
systemctl enable --now docker
install -d -m 0700 /etc/ecommerce-staging /var/backups/ecommerce-staging
