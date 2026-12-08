# Staging environment reference

Keep release.env and app.env in /etc/ecommerce-staging, root-owned mode 0600. Only release.env is used for Compose interpolation. Only app reads app.env. Use independent random DB, Redis, signing and encryption secrets. No production imports. Use synthetic identities and orders.

| Consumer | Settings |
|---|---|
| Compose | BACKEND_IMAGE and SCANNER_IMAGE are approved registry references with sha256 digests. STAGING_APP_ENV=/etc/ecommerce-staging/app.env. DB_PASSWORD, DB_ROOT_PASSWORD and REDIS_PASSWORD are distinct. |
| Spring Boot | JWT_SECRET and exact HTTPS CORS_ALLOWED_ORIGINS are required. Compose fixes staging profile, database name/host, Redis host, graceful shutdown and cookie flags. Flyway migrates and Hibernate validates at startup. Set JAVA_TOOL_OPTIONS=-Xmx768m initially pending combined FFmpeg load. |
| Provider isolation | APP_PROVIDERS_STAGING_PUBLIC_ORIGINS, APP_PAYMENT_CONFIG_ENCRYPTION_KEY, APP_CARRIER_CONFIG_ENCRYPTION_KEY. Configure staging callback destinations only. Keep APP_PAYMENT_MOMO_ENABLED, APP_PAYMENT_PAYPAL_ENABLED, APP_CARRIER_AHAMOVE_ENABLED, APP_EMAIL_SMTP_ENABLED false until each sandbox is verified. See provider-environment-isolation.md for account, endpoint and SMTP checks. |
| Storage | Start APP_STORAGE_CATALOG_ASSETS_ENABLED, APP_STORAGE_REVIEW_IMAGES_ENABLED and APP_STORAGE_PRIVATE_ASSETS_ENABLED false. For each approved group add ENDPOINT, REGION, BUCKET, ACCESS_KEY_ID, SECRET_ACCESS_KEY; catalog also requires PUBLIC_BASE_URL. Preserve equivalent APP_STORAGE_R2_* for catalog rollback. Apply exact bucket policies from storage-deployment.md. |
| Database and Redis | Compose injects service-specific secrets. The root DB credential stays outside app.env. |
| Scanner / updater | Use the repository clamd and FreshClam config. Only updater writes signatures. Only updater needs signature-download egress. |
| Tunnel | Store dedicated tunnel credentials on VM under restricted permissions, independent of app and CI. |
| Pages | Node 24.22.3, VITE_API_BASE_URL=/api/v1 for an approved same-origin proxy, VITE_SITE_URL per site, customer VITE_USE_MOCK_DATA=false. Build-time VITE_* values are public. |

For one replica begin with the low-resource ENV example in runtime-resources.md (Hikari 6, HTTP 24, queue capacities 100). Reserve extra connections for Flyway and operator recovery. Start with one worker per scan/poster/cleanup type. Proposed GB budget: Java + FFmpeg 2, MariaDB 2, Redis 0.5, scanner + updater 4, system + tunnel 1.5, headroom 2. Compare actual MemTotal and container GiB units before launch. Measure scanner reload peak, Redis persistence fork, FFmpeg temp files (at least 100 MiB per concurrent input), DB/backup space, RSS, CPU, throughput, p95 and shutdown together. Codex rootless Docker lacks cgroups; enforce and measure on A1. Two unqualified @Async calls in NotificationServiceImpl still require burst testing with executor/thread identification and drained-task counts; named pool limits alone do not bound them.

Measured on Codex AMD64 with synthetic staging DB and Redis, one reported JVM processor, 512 MiB heap and the low-resource preset: 200 catalog requests on four clients, zero errors, 171.2 requests/s, p50 20.88 ms, p95 43.05 ms, p99 59.31 ms, JVM high-water RSS 481576 KiB, 32 threads and SIGTERM exit in 0.171 s. This run did not overlap scan, signature reload or backup.

A synthetic Spring context using the actual AsyncConfig and NotificationServiceImpl with a blocked mock repository submitted eight sends across both overloads with notification max size 2. All eight entered concurrently on SimpleAsyncTaskExecutor-1 through -8 and completed after releasing the latch. The named pool limit does not control this path. Cap synthetic notification traffic pending an independently scoped executor decision; do not change application policy as part of deployment.
