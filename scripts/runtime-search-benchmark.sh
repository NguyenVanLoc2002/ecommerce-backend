#!/usr/bin/env bash
set -euo pipefail
# An opt-in synthetic test. Testcontainers owns a disposable MariaDB.
# Run each revision on the same idle Docker host with identical cgroup limits.
exec bash ./mvnw -B -Dapi.version=1.44 -Dtest=ProductSearchPerformanceIntegrationTest \
  -Dsearch.performance.enabled=true -Dsearch.performance.catalog-size=2000 \
  -Dsearch.performance.concurrent-users=4 -Dsearch.performance.warmup-requests=16 \
  -Dsearch.performance.requests-per-user=25 test
