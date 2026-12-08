# Storage deployment and dev/test verification

## Buckets and ENV

Use a separate, bucket-scoped S3 token for each group. Use the R2 S3 API endpoint of the account that owns the bucket and region `auto`. Inject credentials from the secret store into the Compose invocation or the application's deployment environment. [.env.example](../.env.example) lists the supported settings with empty secret values. All three feature flags default to false.

| Group | ENV prefix and required suffixes when enabled | Bucket exposure |
| --- | --- | --- |
| Catalog images | `APP_STORAGE_CATALOG_ASSETS_` + `ENDPOINT`, `BUCKET`, `ACCESS_KEY_ID`, `SECRET_ACCESS_KEY`, `PUBLIC_BASE_URL` | Catalog custom domain for delivery. Direct PUT CORS for exact Admin Web origins. Keep application credentials off clients. |
| Review images | `APP_STORAGE_REVIEW_IMAGES_` + `ENDPOINT`, `BUCKET`, `ACCESS_KEY_ID`, `SECRET_ACCESS_KEY` | Private. Backend uploads both objects and authorizes original/thumbnail reads. Browser CORS on this bucket is unnecessary. |
| Private assets | `APP_STORAGE_PRIVATE_ASSETS_` + `ENDPOINT`, `BUCKET`, `ACCESS_KEY_ID`, `SECRET_ACCESS_KEY`, `CLAMAV_HOST`, `CLAMAV_PORT` | Private. Exact client origins for signed PUT. Document and video bytes come from the authorized backend. |

1. Create the buckets in Cloudflare. Disable `r2.dev`, public custom domains and public Worker routes on the review and private buckets. Scope object and multipart permissions to each bucket. Apply the catalog delivery domain only to the catalog bucket. [Catalog instructions](r2-catalog-storage.md) · [Review image instructions](review-media-contract.md)
2. Configure bucket CORS. Catalog and private direct PUTs require `AllowedMethods: ["PUT"]`, `AllowedHeaders: ["Content-Type"]` and `ExposeHeaders: ["ETag"]`. Use only the expected HTTPS origins and the specific loopback origin for the dedicated smoke bucket. The browser supplies the signed Content-Length automatically. Configure the app API CORS using `CORS_ALLOWED_ORIGINS` for Compose or `APP_CORS_ALLOWED_ORIGINS` on a non-prod application profile. The app exposes Content-Range and Accept-Ranges for authorized cross-origin responses.
3. Apply Flyway, then start a candidate with the feature flags false. Confirm catalog URLs, text reviews, review images and return payloads through their existing endpoints. Enable only the group under test. Private storage cleanup uses stable object keys under `private/assets/` and `private/staging/`. Use bucket lifecycle as a fallback to abort incomplete multipart sessions and expire staging keys. Keep canonical object deletion under application control so attachment retention is authoritative.

For catalog settings, use canonical Spring properties or `APP_STORAGE_CATALOG_ASSETS_*`. The bridge resolves a canonical ENV value before the corresponding legacy Spring property or `APP_STORAGE_R2_*` value. Higher-priority direct canonical Spring properties override the bridge. Unset canonical fields can fall back individually. An explicit empty credential overrides the legacy value and fails startup when the group is enabled. Use `true` or `false` for flags. An explicitly empty flag is invalid. Each group has its own S3 connection and bucket.

The base [Docker Compose file](../docker-compose.yml) maps all three groups and the legacy catalog keys into `app`. Compose forwards values from the invocation environment or its env file, preserving the difference between absent keys and empty strings. Spring resolves defaults and aliases. Check syntax with `docker compose --env-file .env.example config --quiet`. Avoid rendering config with live secret values, exporting request URLs, or enabling HTTP wire logs.

### Catalog ENV migration and rollback

1. Deploy the compatible backend with the existing `APP_STORAGE_R2_*` settings. Verify startup and catalog uploads in an approved dev/test environment.
2. In the backend secret store, copy each configured `APP_STORAGE_R2_<SUFFIX>` to `APP_STORAGE_CATALOG_ASSETS_<SUFFIX>` with the same value. Keep the effective flag, endpoint, bucket, key prefix and public URL identical. Keep the legacy keys through this rollout.
3. Restart the backend and verify startup, a disposable upload and public delivery. To restore legacy precedence on the compatible release, remove the canonical overrides entirely and restart. To revert the backend image, restore the previous image with the original legacy settings and explicit Spring profile. Catalog objects and metadata stay in place. Legacy key removal is tracked by BE #156.

## ClamAV on dev/test

Use Docker Compose 2.24.4 or newer and a separate project name. Inject passwords and JWT signing material for a disposable database through the secret store. The override binds the API to loopback and leaves the base deployment configuration unchanged.

```bash
docker compose -p private-storage-test -f docker-compose.yml -f docker-compose.storage-dev.yml up -d
docker compose -p private-storage-test -f docker-compose.yml -f docker-compose.storage-dev.yml ps
```

The scanner listens on TCP 3310 only inside the Compose network. Only the app and scanner join the internal `scanner` network. FreshClam uses a separate egress network and a persistent shared signature volume. The clamd mount is read-only. FreshClam checks 12 times a day and clamd self-checks the database every 600 seconds. Allow DNS and HTTPS egress to the official ClamAV update service for the updater. Scanner PING/PONG indicates reachability and a loaded signature database. The updater has a separate health check that fails when its daily database is missing or was built more than 48 hours ago. Check updater logs and health before enabling the feature. Keep private assets disabled if the updater cannot establish a current database. [ClamAV update guidance](https://docs.clamav.net/manual/Usage/Configuration.html)

| Scanner control | Value and policy |
| --- | --- |
| StreamMaxLength, MaxFileSize | 120 MiB each, above the maximum 100 MiB application upload |
| MaxScanSize | 300 MiB of scan work per submitted file |
| AlertExceedsMax, AlertEncrypted | Yes. A reported size or recursion cutoff or detected encryption goes to quarantine. |
| MaxFiles, MaxScanTime | The daemon's file-count and time cutoffs are disabled so they do not produce a partial scan with a clean result. The application imposes a 90-second scan deadline per attempt and publishes only an explicit clean verdict. |

Unexpected or unavailable scanner responses keep the asset unreadable and retry until the scan deadline. An encrypted file or explicit scan limit verdict stays quarantined. Check the synthetic encrypted-PDF case when changing the image or configuration.

## Capacity and logging

The approved open-upload byte quota remains 512 MiB per customer and 2 GiB per administrative actor. Count every unattached reservation through confirmed deletion, including `DELETE_PENDING`. Limit unattached sessions to 32 per customer and 128 per administrative actor. Retries using the original request key do not consume a second reservation.

Use separate admission ceilings of 2 GiB and 1,024 retained assets per customer, or 8 GiB and 4,096 retained assets per administrative actor. These count attached assets, in-flight multipart reservations and objects waiting on cleanup. Single PUTs reserve two copies during staging and sealing. Existing attachments remain readable when a ceiling is hit. New reservations return `422 PRIVATE_ASSET_QUOTA_EXCEEDED` until capacity becomes available.

These are per-actor application reservations. Provider statistics may include abandoned multipart data, writes already authorized before expiry and uploads created outside the application. Monitor bucket usage, pending deletes, signature age and quarantine volume. Keep bucket tokens scoped and use lifecycle fallback. Repeated short-lived requests and deleted idempotency tombstones still consume database capacity. Watch row growth and apply ingress rate limits according to the existing application policy.

Access logs include the path without query strings. Keep Spring request detail logging and AWS and HTTP wire logging disabled. Configure proxies, tracing and browser recording to omit query strings, Authorization, S3 URLs and signing response bodies.

## Dedicated Cloudflare smoke test

Use only the private `ecommerce-private-assets-smoke` dev/test bucket and synthetic data. Make sure the app uses that exact bucket with a bucket-scoped token, then set `APP_STORAGE_PRIVATE_ASSETS_ENABLED=true` for the isolated candidate. Allow the R2 account endpoint in runtime egress using the environment's standard controls. Set the application and bucket CORS origins to `http://127.0.0.1:4190` for the script below.

Seed fresh fixtures in the candidate database. Use three synthetic accounts with the owner and viewer assigned CUSTOMER and the moderator granted `review.read` and `review.write`. Give the owner a completed order with an unreviewed item and an open return in the same order. [Fixture examples](../src/test/java/com/locnguyen/ecommerce/integration/PrivateAssetIntegrationTest.java) Store the account emails and test passwords in a local mode-0600 JSON file. Supply `owner`, `viewer` and `moderator` as `{email,password}` objects and `orderId`, `returnId`, `itemId` and `productId` as UUIDs.

```bash
export STORAGE_SMOKE_MODE=r2
export APP_STORAGE_PRIVATE_ASSETS_BUCKET=ecommerce-private-assets-smoke
export STORAGE_SMOKE_API=http://127.0.0.1:19084/api/v1
export STORAGE_SMOKE_STORAGE_ORIGIN=https://ACCOUNT_ID.r2.cloudflarestorage.com
export STORAGE_SMOKE_FIXTURE=/path/to/synthetic-fixture.json
export STORAGE_SMOKE_PLAYWRIGHT_MODULE=/path/to/node_modules/playwright/index.mjs
export STORAGE_SMOKE_CHROMIUM=/path/to/chromium
node scripts/private-storage-browser-smoke.mjs
```

The smoke script checks browser PUT and ETag CORS, the exact 16 MiB cutoff, retry/resume, an MP4 just below 100 MiB, a PDF just below 20 MiB, signed Content-Length, the sealed copy, moderation, Range, ticket expiry, replacement and raw anonymous access. The script uses a temporary service worker to forward Bearer and Range headers for native Chromium playback. Tear down the fixture afterward and confirm cleanup in the smoke bucket.

Exercise outage and retention on the isolated candidate separately. Hold ClamAV offline before a scan, verify pending assets are unreadable, then restart the scanner and verify a clean file advances while the encrypted fixture remains in quarantine. Simulate provider outage through the candidate's egress or a test proxy. Verify delete stays pending and blocks a quota bypass until the provider recovers. Verify unattached/upload expiry, expired signed URLs, rejected review visibility and removal after moderation. Confirm PDFs from the administrative path stay hidden from the customer. The automated integration suite uses isolated SeaweedFS, MariaDB, Redis and ClamAV to exercise these controls. Capture evidence from the actual Cloudflare bucket separately.

## Frontend handoff

CW #84 and AW #73 can use the existing review detail and the additive video metadata. A native `<video src>` does not attach a Bearer header. The browser smoke demonstrates a service worker adapter that keeps authorization in memory and forwards Range at request time. Frontend integrations must verify authorized playback and avoid per-list binary downloads. The PDF and video APIs use the existing login and permission model. Unavailable scan or disabled private storage leaves the image and text review flows usable. [Private asset API contract](private-asset-storage.md)

Before choosing replica counts or enabling private asset workers, check the database, temporary disk, ClamAV, FFmpeg and shutdown budgets in the [runtime resource reference](runtime-resources.md).
