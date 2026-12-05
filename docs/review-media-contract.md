# Review image contract (BE #116)

The [BE #47 private storage contract](private-asset-storage.md) documents optional review videos, mixed attachment limits and authenticated Range delivery.

## R2 configuration

Review images use a dedicated R2 bucket with public access disabled. In Cloudflare, disable the r2.dev URL and keep the bucket free of public custom domains or public Workers routes. Scope an R2 token to this bucket and give the backend object read/write access. The backend reuses the catalog S3 client configuration with a separate bucket and credentials. It rejects the catalog bucket name when review storage is enabled. The review upload and download requests go to the backend, so the review bucket needs no browser CORS policy.

Set these values in the deployment secret store:

```text
APP_STORAGE_REVIEW_IMAGES_ENABLED=true
APP_STORAGE_REVIEW_IMAGES_ENDPOINT=https://<account-id>.r2.cloudflarestorage.com
APP_STORAGE_REVIEW_IMAGES_BUCKET=<non-public-review-bucket>
APP_STORAGE_REVIEW_IMAGES_ACCESS_KEY_ID=<bucket-scoped-access-key>
APP_STORAGE_REVIEW_IMAGES_SECRET_ACCESS_KEY=<bucket-scoped-secret>
```

`APP_STORAGE_REVIEW_IMAGES_REGION` defaults to `auto`. Keep the feature disabled until the bucket is configured. Text reviews work with storage disabled. The default cleanup interval is 300,000 ms and can be set through `APP_STORAGE_REVIEW_IMAGES_CLEANUP_FIXED_DELAY_MS`. Verify that an anonymous request to any bucket delivery entry point cannot read an uploaded image before enabling the feature. Video, presigned downloads for private files and resumable uploads remain governed by [BE #47](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/47).

## Customer upload and association

1. Send `POST /api/v1/reviews/media/uploads?orderItemId=<UUID>` as `multipart/form-data` with one `file` part. The authenticated customer must own the order item, the order must be `COMPLETED` and the item must have no review. The response uses the usual API envelope and returns `assetId` and `expiresAt` after both objects are written.
2. Repeat the request for each image. The endpoint accepts still JPEG, PNG and WebP. Each input is limited to 8 MiB, 4,096 pixels per edge and 12 megapixels. The backend validates the declared MIME against the decoded input, re-encodes the pixels and creates a PNG thumbnail with a longest edge of at most 240 pixels. Stored size and MIME describe the serving object. WebP inputs are served as JPEG or PNG. Retrying an upload creates a new asset ID. Keep up to 12 unexpired staged uploads per order item.
3. Send the IDs in display order in the optional `mediaAssetIds` array to the existing `POST /api/v1/reviews`. The maximum is eight distinct IDs. Missing or empty arrays preserve text-only submission. Each image must be ready, unexpired, unattached and bound to the same customer and exact order item. A foreign, unknown or unready ID returns `422 STORAGE_ASSET_NOT_VERIFIED`. A duplicate ID returns a validation error. Review creation and association commit together.
4. Unattached uploads expire after 24 hours. Cleanup deletes both objects and retries failed deletion in later runs. A soft-deleted review immediately loses API access to its images. The attachment records remain available for the existing soft-delete retention behavior.

## Read APIs

| Audience | Detail | Image or thumbnail |
| --- | --- | --- |
| Owner (`CUSTOMER`) | `GET /api/v1/reviews/my/{reviewId}` | Append `/media/{assetId}` |
| Moderator (`STAFF`, `ADMIN`, `SUPER_ADMIN`) | `GET /api/v1/admin/reviews/{reviewId}` | Append `/media/{assetId}` |
| Authenticated storefront viewer | `GET /api/v1/reviews/product/{productId}/{reviewId}` | Append `/media/{assetId}` |

Only the owner and moderators can read attached images while a review is pending or rejected. The storefront requires an approved review for the requested product. All delivery paths check that the review is active and the image belongs to it on every request. Add `?thumbnail=true` for PNG thumbnail bytes. The API sends `Cache-Control: no-store`. Clients use the same bearer authentication as the detail request. For an HTML image element, fetch the bytes with authentication and use a temporary object URL.

- List responses add `mediaCount` and an optional `mediaPreview` with `assetId` and `thumbnailUrl`. Clients fetch the thumbnail separately. One batched database query supplies review-page metadata. List responses make no R2 calls.
- Detail responses add ordered `media[]` with `assetId`, `type: IMAGE`, `contentType`, `sizeBytes`, `width`, `height`, `position`, `url` and `thumbnailUrl`. Text-only reviews have zero images and an empty detail array. The order snapshot field `productImageUrl` still represents the product image.
- Bytes return `404` for unavailable or unauthorized images on an otherwise permitted route. Frontends can retry individual image requests.

Migration V68 adds `review_images`, including an expiry index and a unique position per review. Existing data needs no backfill.

Tracking: [BE #116](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/116), [Admin #60](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/60), [Admin #73](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/73), [Customer #84](https://github.com/NguyenVanLoc2002/ecommerce-customer-web/issues/84).
