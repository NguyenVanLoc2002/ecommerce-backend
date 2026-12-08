#!/usr/bin/env bash
set -euo pipefail
# An opt-in synthetic test. Testcontainers owns a disposable MariaDB.
# Run each revision on the same idle Docker host with identical cgroup limits.
environment=("PATH=$PATH" "HOME=$HOME" "SPRING_PROFILES_ACTIVE=test" "AWS_EC2_METADATA_DISABLED=true")
for key in JAVA_HOME MAVEN_USER_HOME DOCKER_HOST HTTPS_PROXY HTTP_PROXY NO_PROXY https_proxy http_proxy no_proxy; do
  if [[ -v "$key" ]]; then environment+=("$key=${!key}"); fi
done
exec env -i "${environment[@]}" bash ./mvnw -B -Dapi.version=1.44 -Dtest=ProductSearchPerformanceIntegrationTest \
  -Dsearch.performance.enabled=true -Dsearch.performance.catalog-size=2000 \
  -Dsearch.performance.concurrent-users=4 -Dsearch.performance.warmup-requests=16 \
  -Dsearch.performance.requests-per-user=25 test
