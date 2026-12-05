# Private storage for review videos and return PDFs (BE #47)

## Upload and scan contract

API paths below are relative to `/api/v1`. Use the normal bearer token and response envelope for application requests. Direct R2 PUTs use the short-lived URL and the required content type from the signing response.

| Purpose | Upload collection | Actor and limits |
| --- | --- | --- |
| Review video | `/reviews/order-items/{itemId}/video-uploads` | Customer who owns that completed order item and has yet to review it. MP4, up to 100 MiB. |
| Return document | `/orders/{orderId}/returns/{returnId}/documents/uploads` | Customer who owns the active return. PDF, up to 20 MiB. |
| Internal return document | `/admin/orders/{orderId}/returns/{returnId}/documents/uploads` | Staff session with `return.write` on an active return. PDF, up to 20 MiB. |

1. POST to the collection with a UUID `requestKey`, `filename`, `contentType`, exact `sizeBytes` and lowercase hexadecimal `sha256` of the complete file. Replay the same request key and metadata for the same reference after an uncertain response. The response includes `assetId`, `state`, `uploadMode`, `expiresAt`, `partSize`, `partCount` and `uploadedParts`.
2. POST `/{assetId}/parts/{partNumber}` to get `uploadUrl`, `expiresAt`, exact `sizeBytes` and `contentType` when required. The server selects single PUT below 16 MiB and multipart at or above 16 MiB. Single PUT uses part 1. Multipart uses ordered 8 MiB parts with a shorter final part. The URL is valid for at most five minutes. The client sends exactly the given bytes. Send the required `Content-Type` for single PUT, and send raw part bytes for multipart. Browser clients let the browser set Content-Length.
3. GET `/{assetId}` to resume. The API returns the part numbers, sizes and ETags actually stored by R2. Re-sign and resend missing parts or a failed part with the same number. POST `/{assetId}/complete` when all parts are present. For multipart, send `{"parts":[{"number":1,"etag":"..."}]}` with one ETag from the latest successful PUT per part. If a resumed upload returns multiple ETags for a part with uncertain bytes, re-upload that part and use the returned ETag. The backend verifies every manifest entry against the provider part list, completes with provider ETags and checks final object size and type. Single PUT needs no manifest and is sealed by copying the matching staged ETag to a backend-controlled key. A successful completion returns `PENDING_SCAN`.
4. Poll GET `/{assetId}` for the scan result. The worker verifies the sealed object's exact size, full-file SHA-256 and actual file structure. It scans the same verified bytes with ClamAV. The asset becomes `AVAILABLE` only after a clean verdict. Invalid, checksum-mismatched or infected files become `QUARANTINED`. An unavailable scanner keeps files in `PENDING_SCAN` with bounded backoff for up to 24 hours and then places them in `QUARANTINED`.
5. DELETE `/{assetId}` to abort an unattached upload. Cleanup aborts multipart uploads and removes objects with durable retry. Unfinished sessions and available uploads awaiting association have a 24-hour lifetime. Quarantined objects expire after seven days. The 512 MiB customer and 2 GiB administrative open-upload quotas include unattached assets pending deletion. Session and retained storage ceilings are documented in the [deployment runbook](storage-deployment.md). An existing reservation stays bound to its original actor and subject.

`PRIVATE_ASSET_QUOTA_EXCEEDED` maps to 422, conflicting state or upload key to `PRIVATE_ASSET_CONFLICT` (409) and an unavailable storage feature to `STORAGE_CONFIGURATION_INVALID` (503). Unavailable or unauthorized assets under a valid scope are 404. Incomplete, unverified or mismatched uploads use the existing storage errors. Clients should keep file and upload state in memory or store only their upload IDs and part progress. Signed upload URLs and download tickets are credentials and must be kept out of logs and persistent client storage.

## Association and read access

- **Review videos.** Add optional `videoAssetIds` to `POST /reviews`. Assets must be clean, unattached and staged for the same customer and exact order item. Review creation and association are atomic. The combined limit for `mediaAssetIds` images and `videoAssetIds` videos is eight. Images keep their existing order and videos follow in the supplied order. Detail `media[]` includes `type: VIDEO`, size, dimensions, `durationMillis`, position and the authorized URL. Video thumbnail/poster is absent. Lists include the video count with the existing image preview when present.
- **Video Range.** Use the detail response's `/videos/{assetId}` URL with bearer authentication. The backend checks the active review and attachment on each request. Owner and moderators with `review.read` can see the video while pending or rejected. Authenticated storefront viewers require an approved review for the exact product. The response supports full reads or one byte range (206, or 416 for an unsatisfiable or multiple range), with `Cache-Control: private, no-store`. Soft deletion revokes access immediately and makes the object eligible for cleanup. Clients integrating playback must send authorization on each Range request.
- **Return documents.** Use the collection above without `/uploads`. PUT `/{assetId}` to attach a clean PDF to its bound return, optionally with `?replaces={oldAssetId}`. DELETE `/{assetId}` revokes the document. Replacement attaches the new document and revokes the old in one transaction. The return owner can list, read and modify their own uploads. Staff with `return.read` can list and read both customer and internal PDFs. Internal PDFs are staff-visible. Staff with `return.write` can attach, replace and delete. Closed returns stop accepting changes and their attached PDFs expire 90 days after closure.
- **PDF delivery.** POST `/{assetId}/download` returns a backend `url` and `expiresAt` for 60 seconds. GET that URL with the same identity and permission. The token is bound to the actor, return and asset. The backend checks the asset and scope again and serves it as a download with `no-store`. Pagination for the document list uses `page` and `size` (1–50).

## Deployment on dev/test

Apply Flyway V75 first. It adds the private asset and quota lock tables. It requires no backfill and preserves the catalog, review images and existing return and review payloads. Deploy backend code with private assets disabled until a dedicated bucket and scanner are ready.

The [storage deployment runbook](storage-deployment.md) describes the shared ENV template, Compose overlay and dedicated Cloudflare browser smoke.

| Environment variable | Purpose |
| --- | --- |
| `APP_STORAGE_PRIVATE_ASSETS_ENABLED` | Defaults to false |
| `APP_STORAGE_PRIVATE_ASSETS_ENDPOINT`, `APP_STORAGE_PRIVATE_ASSETS_REGION` | R2 S3 API endpoint and region, with region defaulting to `auto` |
| `APP_STORAGE_PRIVATE_ASSETS_BUCKET`, `APP_STORAGE_PRIVATE_ASSETS_ACCESS_KEY_ID`, `APP_STORAGE_PRIVATE_ASSETS_SECRET_ACCESS_KEY` | Dedicated private bucket and bucket-scoped credentials |
| `APP_STORAGE_PRIVATE_ASSETS_CLAMAV_HOST`, `APP_STORAGE_PRIVATE_ASSETS_CLAMAV_PORT` | ClamAV on a private network, with port defaulting to 3310 |
| `APP_STORAGE_PRIVATE_ASSETS_SCAN_DELAY_MS`, `APP_STORAGE_PRIVATE_ASSETS_CLEANUP_DELAY_MS` | Worker polling intervals, with defaults 10 s and 60 s |

Keep public access and custom delivery domains disabled on this bucket. Configure R2 CORS for PUT and Content-Type only on deployed customer and admin origins, and expose the ETag response header. Set an R2 lifecycle fallback to abort incomplete multipart uploads and expire objects under `private/staging/`. Keep canonical `private/assets/` retention under the backend lifecycle. Use a secret store for credentials. Restrict ClamAV to the application network and keep signatures current. Set its stream and per-file limits above 100 MiB and allow enough scan time for a full maximum-size file. The backend targets a scan verdict within five minutes under normal load and times out an individual ClamAV attempt after 90 seconds.

Forward structured storage logs to the existing audit sink. Track scan lag/retry, quarantine counts, cleanup lag and failed S3 operations. Track proof of revoked access using the backend endpoints and a probe that asserts an anonymous request cannot read a raw object. Storage logs include asset/reference identifiers and outcome. Configure reverse proxies and HTTP tracing to omit query strings and signed response URLs for delivery and signing endpoints. Test the actual deployed Cloudflare R2 provider and scanner before enabling the feature.

Review and Returns depend on the Stored Asset module's public services for attachment and upload lifecycle. Each domain owns authorization for its resource. Storage depends on neither domain. Repository queries own quota locking, batch metadata reads and expiry candidates. DB state and timestamps serve as the durable retry queue for reconciliation and deletion.

[Cloudflare R2 S3 compatibility](https://developers.cloudflare.com/r2/api/s3/api/) · [ClamD streaming protocol](https://docs.clamav.net/manual/Usage/ClamdProtocol.html)

## Test commands

`./mvnw -Dtest=PrivateAssetFormatTest,ModularArchitectureTest test` runs the fast tests. The regular Maven `verify` gate includes `PrivateAssetIntegrationTest`, which uses MariaDB, Redis, SeaweedFS and ClamAV via Testcontainers. Run it on its own with `./mvnw -Dtest=PrivateAssetIntegrationTest test`. It uses synthetic accounts, a generated one-second color clip and generated PDFs. The ClamAV container adds a synthetic hash signature to verify quarantine without a harmful sample. Use the repo's Docker API override when required by the local daemon.
