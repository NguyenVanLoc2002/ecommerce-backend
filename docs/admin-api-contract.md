# Admin API Contract

This document covers only the current admin API surface under `/api/v1/admin/**`.

Source of truth:
- `src/main/java/com/locnguyen/ecommerce/domains/admin/controller/*`
- `src/main/java/com/locnguyen/ecommerce/domains/notification/controller/AdminNotificationController.java`
- `src/main/java/com/locnguyen/ecommerce/domains/review/controller/AdminReviewController.java`
- related DTOs, services, and shared response types

Excluded on purpose:
- legacy admin-only review moderation routes under `/api/v1/reviews/**`
- all public/customer routes outside `/api/v1/admin/**`

Shared response, error, auth, enum, and pagination rules are defined in [api-common.md](./api-common.md).

---

## 1. Access model

- All routes here require `Authorization: Bearer <accessToken>`.
- Admin and staff users authenticate through the same public `POST /api/v1/auth/login` endpoint used by customers.
- The shared auth backend returns only the access token in the JSON response body for all user types.
- The shared auth backend stores the refresh token in an HttpOnly cookie for all user types.
- There is no separate admin login controller or separate admin refresh-token mechanism.
- URL-level access for `/api/v1/admin/**` requires an active staff session.
- Endpoint permissions are resolved on the server. See [Staff effective permissions](staff-permissions.md) for the catalog, overrides, delegation and API.

Default role grants by module:

- `ADMIN`, `SUPER_ADMIN` only:
  - admin products and variants
  - admin product attributes (and their values)
  - admin promotions
  - admin notifications broadcast
  - admin audit logs
  - admin users
  - admin customer mutations (`PATCH`/`DELETE` under `/api/v1/admin/customers`)
  - admin order cancel
  - admin inventory mutations
  - admin warehouse mutations
  - admin voucher mutations
- `STAFF`, `ADMIN`, `SUPER_ADMIN`:
  - category CRUD
  - brand CRUD
  - inventory reads
  - warehouse reads
  - order reads and non-cancel transitions
  - payments
  - shipments
  - invoices
  - `/api/v1/admin/reviews`
  - admin customer reads (`GET` under `/api/v1/admin/customers`)

---

## 2. Product

### DTOs

- `ProductFilter`
  - `keyword`
  - `categoryId`
  - `brandId`
  - `status`
  - `minPrice`
  - `maxPrice`
  - `featured`
- `ProductListItemResponse`
  - `id`, `name`, `slug`, `shortDescription`, `thumbnailUrl`
  - `minPrice`, `maxPrice`
  - `status`, `featured`
  - `brandName`, `categoryNames`
  - `createdAt`
- `ProductDetailResponse`
  - `id`, `name`, `slug`, `shortDescription`, `description`
  - `minPrice`, `maxPrice` (derived from each non-deleted variant's sale price when present, otherwise base price)
  - `status`, `featured`
  - `brand`, `categories`, `variants`, `media`
  - `createdAt`, `updatedAt`
- `CreateProductRequest`
  - `name`: required, max 255
  - `slug`: required, max 255
  - `shortDescription`: optional, max 500
  - `description`: optional
  - `brandId`: optional
  - `categoryIds`: optional list of UUID
  - `status`: optional
  - `featured`: optional
- `UpdateProductRequest`
  - partial update version of the same fields

### Variant DTOs

- `VariantResponse`
  - `id`, `productId`, `sku`, `barcode`, `variantName`
  - `basePrice`, `salePrice`, `compareAtPrice`
  - `weightGram`, `status`
  - `attributes`: list of `VariantAttributeResponse`
- `VariantAttributeResponse`
  - `attributeId`, `attributeName`, `attributeCode`
  - `valueId`, `value`, `displayValue`
- `MediaResponse`
  - `id`, `mediaUrl`, `storageKey`, `contentType`, `sizeBytes`, `originalFilename`, `provider`, `mediaType`, `sortOrder`, `primary`, `variantId`
- `CreateVariantRequest`
  - `sku`: optional, max 100. Server generates one when blank or `autoGenerateSku=true`.
  - `autoGenerateSku`: optional boolean
  - `barcode`: optional, max 100. Uniqueness enforced when present.
  - `autoGenerateBarcode`: optional boolean — server generates when true or barcode blank
  - `variantName`: optional, max 255. Server builds from selected attribute display values when blank or `autoGenerateVariantName=true`.
  - `autoGenerateVariantName`: optional boolean
  - `basePrice`: required, `>= 0`
  - `salePrice`: optional, `>= 0`, must be `<= basePrice`
  - `compareAtPrice`: optional, `>= 0`, must be `>= basePrice`
  - `weightGram`: optional, must be `> 0` when present
  - `status`: optional
  - `attributeValueIds`: set of `ProductAttributeValue` UUIDs (must be `VARIANT`-typed; at most one value per attribute)
- `UpdateVariantRequest`
  - partial update version of the same fields. If `attributeValueIds` is provided, the variant's attribute set is replaced.

### Variant validation rules

- `attributeValueIds` must reference existing values whose attribute is of type `VARIANT`. Sending a `DESCRIPTIVE` attribute value yields `VARIANT_ATTRIBUTE_INVALID`.
- A variant cannot select more than one value from the same attribute (`VARIANT_ATTRIBUTE_INVALID`).
- The same attribute-value combination cannot occur twice within the same product (`VARIANT_COMBINATION_DUPLICATE`).
- `basePrice` is required and must be `>= 0`. `salePrice <= basePrice`. `compareAtPrice >= basePrice`. Violations yield `VARIANT_INVALID_PRICE`.
- `weightGram` must be `> 0` when present (`VARIANT_INVALID_WEIGHT`).
- Manually supplied `sku` must be unique (`SKU_ALREADY_EXISTS`); manually supplied `barcode` must be unique (`BARCODE_ALREADY_EXISTS`).

### GET `/api/v1/admin/products`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`; `STAFF` is restricted to Category, Brand and Carrier image purposes. Product and Customer image purposes require `ADMIN` or `SUPER_ADMIN`.
- Description: list all products, including non-public statuses
- Soft-delete behavior:
  - soft-deleted products are excluded by default; `isDeleted=true` returns
    soft-deleted only, `includeDeleted=true` returns both
- Filters:
  - `keyword`, `categoryId`, `brandId`, `status`, `minPrice`, `maxPrice`, `featured`
  - `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,desc`
- Keyword search:
  - When `keyword` is blank the standard JPA Specification is used.
  - When `keyword` has text MariaDB FULLTEXT is used:
    `MATCH(products.name, products.slug, products.search_text) AGAINST (? IN BOOLEAN MODE)`.
  - Search is case-insensitive and accent-insensitive (`Áo` → `ao`,
    `Đầm` → `dam`); reserved BOOLEAN MODE characters in user input are stripped.
  - Results are ordered by FULLTEXT relevance first, then by the requested
    `sort` (whitelisted: `createdAt`, `updatedAt`, `name`, `status`, `featured`).
  - `minPrice` / `maxPrice` must match the **same** variant; soft-deleted
    variants are excluded.
  - `products.search_text` is internal — never returned.
- Response:
  - `ApiResponse<PagedResponse<ProductListItemResponse>>`

### GET `/api/v1/admin/products/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: get full product detail without public status filtering
- Soft-delete behavior:
  - a soft-deleted product returns `PRODUCT_NOT_FOUND`
  - returned `categories[]` and `variants[]` exclude soft-deleted children
- Response:
  - `ApiResponse<ProductDetailResponse>`

### POST `/api/v1/admin/products`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create product
- Reference behavior:
  - `brandId` and every `categoryId` must reference active rows
- Request body:
  - `CreateProductRequest`
- Current HTTP status:
  - `200 OK`
- Response:
  - `ApiResponse<ProductDetailResponse>`

### PATCH `/api/v1/admin/products/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update product
- Reference behavior:
  - `brandId` and every `categoryId` must reference active rows
- Request body:
  - `UpdateProductRequest`
- Response:
  - `ApiResponse<ProductDetailResponse>`

### DELETE `/api/v1/admin/products/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete product
- Response:
  - `ApiResponse<Void>`

### POST `/api/v1/admin/catalog-uploads`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: creates a short-lived presigned `PUT` URL. The server creates the object key; it never accepts a client-selected path or returns R2 credentials.
- Request: `purpose` (`CATALOG_IMAGE`, `CATEGORY_IMAGE`, `BRAND_LOGO`, `CUSTOMER_AVATAR`, or `CARRIER_LOGO`), `originalFilename`, `contentType` (`image/jpeg`, `image/png`, or `image/webp`), and exact positive `sizeBytes` within the configured limit.
- Response: `201 ApiResponse<PresignedCatalogUploadResponse>` with `assetId`, `storageKey`, `uploadUrl`, `expiresAt`, `requiredContentType`, `status=REQUESTED`, and `associationStatus=UNATTACHED`.

### POST `/api/v1/admin/catalog-uploads/complete`

- Access: same purpose-specific roles as upload intent; only the creating actor may complete the intent.
- Description: verifies object existence, stored content type, exact size, and JPEG/PNG/WebP byte signature before its `storageKey` can be attached to an entity. Completion is idempotent for the same uploader.
- Request: `storageKey`.
- Response: `200 ApiResponse<CatalogAssetResponse>` with `assetId`, public custom-domain `mediaUrl`, `storageKey`, verified metadata, `status=VERIFIED` (or `ATTACHED` for an idempotent repeat), and `associationStatus` (`UNATTACHED` or `ATTACHED`).
- Attach requests must use the purpose-specific key field. An asset can be associated with only one entity, and only after verification. Repeating complete/attach for the same actor and association is idempotent; attaching to another entity or a second managed image conflicts. Replacements update the entity and association in one transaction; detached objects enter retryable cleanup only after no association remains. Upload intents expire at their returned `expiresAt` (configured 1–900 second presign TTL); abandoned REQUESTED/VERIFIED uploads and unassociated ATTACHED assets are cleaned after the configured orphan-retention interval.
- Configuration and R2 CORS/custom-domain setup: [r2-catalog-storage.md](r2-catalog-storage.md).

### POST `/api/v1/admin/products/{productId}/media`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: attach a verified R2 catalog image or a legacy external URL to a product gallery or one of its active variants.
- Request:
  - exactly one of `storageKey` (verified response from `/catalog-uploads/complete`) or legacy `mediaUrl` (HTTP(S), max 500 characters)
  - `mediaType`: optional `IMAGE` (default) or `VIDEO`
  - `sortOrder`: optional integer, minimum `0` (default `0`)
  - `primary`: optional boolean (default `false`); only `IMAGE` may be primary
  - `variantId`: optional UUID; when supplied it must identify an active variant of `{productId}`
- Primary rule: at most one `IMAGE` is primary for a product across both gallery and variant media. Creating a new primary clears the old primary.
- Response: `201 ApiResponse<MediaResponse>`

### PATCH `/api/v1/admin/products/{productId}/media/{mediaId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partially update an asset, type, sort order, primary flag, or variant assignment. Send `variantId: null` to move media back to the product gallery. Asset associations are updated transactionally; object cleanup checks that no association remains.
- Validation and primary rules match the create endpoint. `mediaId` must belong to `{productId}`.
- Response: `200 ApiResponse<MediaResponse>`

### DELETE `/api/v1/admin/products/{productId}/media/{mediaId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: permanently removes the `product_media` metadata row. A managed R2 object is put into retryable deletion after the transaction; a legacy URL is never deleted remotely.
- Response: `204 ApiResponse<Void>`

### GET `/api/v1/admin/products/{productId}/variants`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: list variants for a product
- Soft-delete behavior:
  - soft-deleted variants are excluded by default
- Filters:
  - `isDeleted`, `includeDeleted`
- Response:
  - `ApiResponse<List<VariantResponse>>`

### POST `/api/v1/admin/products/{productId}/variants`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create variant for a product
- Request body:
  - `CreateVariantRequest`
- Current HTTP status:
  - `200 OK`
- Response:
  - `ApiResponse<VariantResponse>`

### PATCH `/api/v1/admin/products/{productId}/variants/{variantId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update variant
- Request body:
  - `UpdateVariantRequest`
- Response:
  - `ApiResponse<VariantResponse>`

### POST `/api/v1/admin/products/search/reindex`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: rebuild `products.search_text` for every active product.
  Run once after deploying the FULLTEXT migration (V17) and any time a bulk
  data fix has bypassed the create/update service path. Processes products
  in batches of 200 inside per-batch transactions.
- Response:
  - `ApiResponse<ReindexResult>` where `ReindexResult = { totalProcessed }`

### DELETE `/api/v1/admin/products/{productId}/variants/{variantId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete variant
- Response:
  - `ApiResponse<Void>`

---

## 2.b Product Attribute

Reusable attribute definitions used to build variant pickers and tag descriptive product traits.

### DTOs

- `ProductAttributeFilter`
  - `type`: optional `VARIANT` or `DESCRIPTIVE`
  - `keyword`: optional partial, case-insensitive match on `name` or `code`
  - `isDeleted`, `includeDeleted`
- `ProductAttributeResponse`
  - `id`, `name`, `code`, `type`
  - `values`: list of `ProductAttributeValueResponse`
  - `createdAt`, `updatedAt`
- `ProductAttributeValueResponse`
  - `id`, `value`, `displayValue`
- `CreateProductAttributeRequest`
  - `name`: required, max 100
  - `code`: required, max 50 — normalized to upper snake-case server-side
  - `type`: required (`VARIANT` or `DESCRIPTIVE`)
  - `values`: optional list of `CreateProductAttributeValueRequest`
- `UpdateProductAttributeRequest`
  - partial update of the same fields. When `values` is provided, the value set is **replaced**.
- `CreateProductAttributeValueRequest`
  - `value`: required, max 100
  - `displayValue`: optional, max 100

### GET `/api/v1/admin/product-attributes`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: list product attributes (paginated). Pass `type=VARIANT` to fetch the dataset used by the variant attribute picker.
- Soft-delete behavior:
  - soft-deleted attributes are excluded by default
  - each returned `values[]` list excludes soft-deleted attribute values
- Filters:
  - `type`, `keyword`, `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,desc`
- Response:
  - `ApiResponse<PagedResponse<ProductAttributeResponse>>`

### GET `/api/v1/admin/product-attributes/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: fetch one attribute
- Soft-delete behavior:
  - a soft-deleted attribute is treated as not found
- Errors:
  - `PRODUCT_ATTRIBUTE_NOT_FOUND` (404)
- Response:
  - `ApiResponse<ProductAttributeResponse>`

### POST `/api/v1/admin/product-attributes`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create a product attribute (optionally seed initial values)
- Uniqueness rule:
  - `code` remains reserved even if an older attribute with the same code was soft-deleted, because the database unique constraint still applies
- Request body:
  - `CreateProductAttributeRequest`
- Errors:
  - `PRODUCT_ATTRIBUTE_CODE_ALREADY_EXISTS` (409)
  - `PRODUCT_ATTRIBUTE_VALUE_ALREADY_EXISTS` (409) — duplicate value in request
- Response:
  - `ApiResponse<ProductAttributeResponse>`

### PUT `/api/v1/admin/product-attributes/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update. If `values` is provided, the value set is replaced. Existing values that are still in use by variants cannot be removed.
- Soft-delete behavior:
  - the target attribute must be active; a soft-deleted attribute returns `PRODUCT_ATTRIBUTE_NOT_FOUND`
  - soft-deleted values are not returned in the response payload
- Uniqueness rule:
  - attribute `code` and per-attribute `value` uniqueness still consider soft-deleted rows reserved
- Request body:
  - `UpdateProductAttributeRequest`
- Errors:
  - `PRODUCT_ATTRIBUTE_NOT_FOUND` (404)
  - `PRODUCT_ATTRIBUTE_CODE_ALREADY_EXISTS` (409)
  - `PRODUCT_ATTRIBUTE_VALUE_IN_USE` (409)
- Response:
  - `ApiResponse<ProductAttributeResponse>`

### DELETE `/api/v1/admin/product-attributes/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete the attribute and soft-delete its values. There is no hard-delete behavior for product attributes or product attribute values through this API. Variant snapshots remain intact because `variant_attribute_values` join rows are not touched.
- Response:
  - `ApiResponse<Void>`

### POST `/api/v1/admin/product-attributes/{attributeId}/values`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: add a single value under an attribute
- Uniqueness rule:
  - a value remains reserved under the same attribute even if an older row with that value was soft-deleted
- Request body:
  - `CreateProductAttributeValueRequest`
- Errors:
  - `PRODUCT_ATTRIBUTE_NOT_FOUND` (404)
  - `PRODUCT_ATTRIBUTE_VALUE_ALREADY_EXISTS` (409)
- Response:
  - `ApiResponse<ProductAttributeValueResponse>`

### PUT `/api/v1/admin/product-attributes/{attributeId}/values/{valueId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: update a single attribute value
- Soft-delete behavior:
  - the attribute and value must both be active; soft-deleted rows return `PRODUCT_ATTRIBUTE_VALUE_NOT_FOUND`
- Request body:
  - `CreateProductAttributeValueRequest`
- Errors:
  - `PRODUCT_ATTRIBUTE_VALUE_NOT_FOUND` (404)
  - `PRODUCT_ATTRIBUTE_VALUE_ALREADY_EXISTS` (409)
- Response:
  - `ApiResponse<ProductAttributeValueResponse>`

### DELETE `/api/v1/admin/product-attributes/{attributeId}/values/{valueId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete a single value. Rejected with `PRODUCT_ATTRIBUTE_VALUE_IN_USE` if any active variant still references it. There is no hard-delete behavior for attribute values through this API.
- Response:
  - `ApiResponse<Void>`

---

## 3. Category

### DTOs

- `CategoryFilter`
  - `name`
  - `slug`
  - `parentId`
  - `status`
  - `isDeleted`, `includeDeleted`
- `CategoryResponse`
  - `id`, `parentId`, `name`, `slug`, `description`, `imageUrl`, `imageStorageKey`
  - `status`, `sortOrder`, `createdAt`
- `CreateCategoryRequest`
  - `parentId`: optional
  - `name`: required, max 100
  - `slug`: required, max 255
  - `description`: optional
  - `imageUrl`: optional
  - `imageStorageKey`: optional verified `CATEGORY_IMAGE` asset; mutually exclusive with `imageUrl`
  - `sortOrder`: optional
- `UpdateCategoryRequest`
  - partial update version of:
  - `parentId`, `name`, `slug`, `description`, `imageUrl`, `imageStorageKey`, `status`, `sortOrder`

### GET `/api/v1/admin/categories`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list categories
- Soft-delete behavior:
  - soft-deleted categories are excluded by default
- Filters:
  - `name`, `slug`, `parentId`, `status`, `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`
- Response:
  - `ApiResponse<PagedResponse<CategoryResponse>>`

### POST `/api/v1/admin/categories`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create category
- Reference behavior:
  - `parentId`, when provided, must reference an active category
- Request body:
  - `CreateCategoryRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<CategoryResponse>`

### PATCH `/api/v1/admin/categories/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: partial update category
- Soft-delete behavior:
  - a soft-deleted category returns `CATEGORY_NOT_FOUND`
- Reference behavior:
  - `parentId`, when provided, must reference an active category
- Request body:
  - `UpdateCategoryRequest`
- Response:
  - `ApiResponse<CategoryResponse>`

### DELETE `/api/v1/admin/categories/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete category
- Response:
  - `ApiResponse<Void>`

---

## 4. Brand

### DTOs

- `BrandFilter`
  - `name`
  - `status`
  - `isDeleted`, `includeDeleted`
- `BrandResponse`
  - `id`, `name`, `slug`, `logoUrl`, `logoStorageKey`, `description`
  - `sortOrder`, `status`, `createdAt`
- `CreateBrandRequest`
  - `name`: required, max 100
  - `slug`: required, max 255
  - `logoUrl`: optional
  - `logoStorageKey`: optional verified `BRAND_LOGO` asset; mutually exclusive with `logoUrl`
  - `description`: optional
- `UpdateBrandRequest`
  - partial update version of:
  - `name`, `slug`, `logoUrl`, `logoStorageKey`, `description`, `status`

### GET `/api/v1/admin/brands`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list brands
- Soft-delete behavior:
  - soft-deleted brands are excluded by default
- Filters:
  - `name`, `status`, `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=sortOrder,asc`
- Response:
  - `ApiResponse<PagedResponse<BrandResponse>>`

### POST `/api/v1/admin/brands`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create brand
- Request body:
  - `CreateBrandRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<BrandResponse>`

### PATCH `/api/v1/admin/brands/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: partial update brand
- Soft-delete behavior:
  - a soft-deleted brand returns `BRAND_NOT_FOUND`
- Request body:
  - `UpdateBrandRequest`
- Response:
  - `ApiResponse<BrandResponse>`

### DELETE `/api/v1/admin/brands/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete brand
- Response:
  - `ApiResponse<Void>`

---

## 4.a Conditional updates for Quick Edit

The admin Brand, Category and Customer list items, detail reads and write responses expose `writeVersion` as an opaque string. Clients must copy the value as received from the row they reviewed. It is scoped to that record. Public catalog responses omit it.

Send `writeVersion` in the JSON body of:

- `PATCH /api/v1/admin/brands/{id}` with the changed `status`.
- `PATCH /api/v1/admin/categories/{id}` with the changed `status` and/or `sortOrder`.
- `PATCH /api/v1/admin/customers/{id}/status` with the new account `status`.

A successful write returns the latest values and current version in `data`. Same-value requests can return the current version without changing the record. Legacy clients can omit the field and continue to use the original partial-update behavior.

A stale version returns HTTP 409 with code `CONCURRENT_MODIFICATION` and leaves the resource unchanged. Recover using the authorized admin GET for that record, including `GET /api/v1/admin/brands/{id}`. Review the returned server values and obtain fresh confirmation before submitting another change. Missing or deleted resources keep their existing 404 behavior. The existing role checks apply before the version check.

Brand and Category use their persisted entity versions. Customer combines its profile version with the linked account version so a profile edit or account write can invalidate the original snapshot. Recording a successful sign-in does not change that snapshot. Customer status sort uses the linked User status and continues to accept the existing `sort=status,asc` or `sort=status,desc` query.

## 4.b Carrier

Carrier catalog and per-store carrier configuration used by shipment creation.

### DTOs

- `CarrierFilter`
  - `keyword`
  - `providerType`
  - `status`
  - `enabled`
- `CarrierResponse`
  - `id`, `code`, `name`, `providerType`, `status`
  - `logoUrl`, `logoStorageKey`, `description`
  - `configEnabled`, `baseUrl`
  - `hasApiKey`, `hasSecretKey`, `hasWebhookSecret`
  - `connectionStatus`, `lastHealthCheckAt`, `lastHealthCheckError`
  - `createdAt`, `updatedAt`
- `CreateCarrierRequest`
  - `code`: required, max 50
  - `name`: required, max 200
  - `providerType`: required enum, currently supports `MANUAL`, `MOCK`, `AHAMOVE`, `GHN`, `GHTK`
  - `status`: optional, defaults to `ACTIVE`
  - `logoUrl`, `description`: optional, max 500
  - `logoStorageKey`: optional verified `CARRIER_LOGO` asset; mutually exclusive with `logoUrl`
- `UpdateCarrierRequest`
  - partial update version of:
  - `code`, `name`, `providerType`, `status`, `logoUrl`, `logoStorageKey`, `description`
- `UpdateCarrierConfigRequest`
  - `apiKey`, `secretKey`, `webhookSecret`: optional plain-text inputs; server encrypts before persistence
  - `baseUrl`: optional, max 500
  - `enabled`: optional boolean
  - raw `configJson` is not accepted or returned by normal admin operations
  - legacy AhaMove data remains server-side only during the compatibility window documented in `docs/carrier-config-legacy-retirement.md`
- `UpdateAhamoveIntegrationRequest`
  - `apiKey`, `secretKey`, `webhookSecret`: optional plain-text secret inputs; encrypted before persistence
  - `baseUrl`: optional, max 500
  - `enabled`: optional boolean
  - `phone`: optional, max 50, provider account phone used to mint AhaMove bearer tokens
  - `brandName`: optional, max 200
  - `pickupWarehouseId`: optional UUID of the active warehouse that owns pickup details; new integrations should use this field
  - `pickupAddress`: optional, max 500
  - `pickupShortAddress`: optional, max 255
  - `pickupName`: optional, max 200
  - `pickupPhone`: optional, max 50
  - `pickupLat`: optional decimal, range `[-90, 90]`
  - `pickupLng`: optional decimal, range `[-180, 180]`
  - `defaultServiceCode`: optional, max 100, staging default usually `BIKE`
  - `defaultPaymentMethod`: optional, max 50, typically `CASH`
- `AhamoveIntegrationResponse`
  - `carrierId`, `carrierCode`, `carrierName`
  - `enabled`, `baseUrl`
  - `hasApiKey`, `hasSecretKey`, `hasWebhookSecret`
  - `phone`, `brandName`
  - `pickupWarehouseId`
  - `pickupAddress`, `pickupShortAddress`, `pickupName`, `pickupPhone`
  - `pickupLat`, `pickupLng`
  - `defaultServiceCode`, `defaultPaymentMethod`
  - `connectionStatus`, `lastHealthCheckAt`, `lastHealthCheckError`
  - `maskedWebhookToken`
- `TestAhamoveConnectionRequest`
  - optional connection overrides used only for the current test:
  - `apiKey`, `baseUrl`, `phone`
- `AhamoveConnectionTestResponse`
  - `success`
  - `status`: `NOT_CONFIGURED`, `CONNECTED`, `FAILED`
  - `message`
  - `resolvedBaseUrl`, `resolvedPhone`
- `AhamoveWebhookTokenResponse`
  - `token`: raw token returned exactly once when generated
  - `maskedToken`
  - `generatedAt`
- `AhamoveWebhookSetupResponse`
  - `webhookUrl`
  - `authHeader`
  - `authScheme`
  - `hasWebhookToken`
  - `maskedWebhookToken`
  - `instructions`
- `ToggleCarrierRequest`
  - `active`: required boolean

### GET `/api/v1/admin/carriers`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list carriers
- Filters:
  - `keyword`, `providerType`, `status`, `enabled`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,asc`
- Response:
  - `ApiResponse<PagedResponse<CarrierResponse>>`

### GET `/api/v1/admin/carriers/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get one carrier and its config flags
- Response:
  - `ApiResponse<CarrierResponse>`

### POST `/api/v1/admin/carriers`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create a carrier catalog entry
- Request body:
  - `CreateCarrierRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<CarrierResponse>`

### PATCH `/api/v1/admin/carriers/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: partial update carrier metadata
- Request body:
  - `UpdateCarrierRequest`
- Response:
  - `ApiResponse<CarrierResponse>`

### PUT `/api/v1/admin/carriers/{id}/config`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: save or update generic per-store carrier config
- Production note:
  - this endpoint remains supported for backward compatibility
  - production admin UI should use provider-specific typed integration endpoints when available
- Sensitive-field handling:
  - raw secrets are accepted only in the request body
  - secrets are encrypted before persistence
  - responses never return raw `apiKey`, `secretKey`, or `webhookSecret`
  - responses expose only boolean flags: `hasApiKey`, `hasSecretKey`, `hasWebhookSecret`
- Response:
  - `ApiResponse<CarrierResponse>`

### GET `/api/v1/admin/carriers/{id}/integration/ahamove`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get typed production-facing AhaMove integration settings for one carrier
- Response:
  - `ApiResponse<AhamoveIntegrationResponse>`

### PUT `/api/v1/admin/carriers/{id}/integration/ahamove`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: save structured AhaMove integration settings without forcing admin users to hand-write `configJson`
- Behavior:
  - secrets are encrypted before persistence
  - typed pickup/service/account fields are persisted in dedicated columns
  - when `pickupWarehouseId` is supplied, shipment requests resolve pickup details from that active warehouse; it must contain address, contact name, contact phone, latitude, and longitude
  - without `pickupWarehouseId`, existing typed pickup fields and server-side legacy data remain supported during the compatibility window
  - normal admin responses never expose raw legacy configuration data
  - when `enabled=true`, the backend validates that the effective config is complete enough for runtime use
- AhaMove staging notes:
  - base URL default: `https://partner-apistg.ahamove.com`
  - partner portal: `https://partnerstg.ahamove.com/v2/records`
  - store/account phone: `84338710667`
  - brand/store name: `Locen Studio`
  - never store real API keys in docs or source; use encrypted carrier config or env placeholders only
- Response:
  - `ApiResponse<AhamoveIntegrationResponse>`

### POST `/api/v1/admin/carriers/{id}/integration/ahamove/test-connection`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: validate that the current or overridden AhaMove credentials can mint a provider access token
- Request body:
  - `TestAhamoveConnectionRequest`
- Behavior:
  - safe transient test only; does not create a shipment
  - if a persisted carrier config exists, the backend updates `connectionStatus`, `lastHealthCheckAt`, and `lastHealthCheckError`
- Response:
  - `ApiResponse<AhamoveConnectionTestResponse>`

### POST `/api/v1/admin/carriers/{id}/integration/ahamove/webhook-token`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: rotate and persist a new webhook token for AhaMove callbacks
- Behavior:
  - returns the raw token exactly once in the response
  - subsequent read APIs return only a masked value
- Response:
  - `ApiResponse<AhamoveWebhookTokenResponse>`

### GET `/api/v1/admin/carriers/{id}/integration/ahamove/webhook-setup`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: return the public webhook URL and header/token setup instructions for the AhaMove partner portal
- Runtime prerequisite:
  - `app.carrier.webhook-public-base-url` must be configured on the backend deployment
- Response:
  - `ApiResponse<AhamoveWebhookSetupResponse>`

### PATCH `/api/v1/admin/carriers/{id}/toggle`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: enable or disable a carrier catalog entry by switching `status` between `ACTIVE` and `INACTIVE`
- Request body:
  - `ToggleCarrierRequest`
- Response:
  - `ApiResponse<CarrierResponse>`

### Carrier error codes

- `CARRIER_NOT_FOUND`
- `CARRIER_CONFIG_MISSING`
- `CARRIER_CONFIG_DISABLED`
- `CARRIER_REQUEST_FAILED`
- `CARRIER_WEBHOOK_SIGNATURE_INVALID`
- `CARRIER_PROVIDER_STATUS_UNKNOWN`
- `CARRIER_PROVIDER_NOT_SUPPORTED`

---

### Shipping policy (#88)

See [Shipping policy API](shipping-policy.md#api) for versioned publication, live visibility and permissions.

See also [Vietnam province/ward lookup](address-catalog.md) for the independent reference-data APIs.

See [shipping operating calendars](shipping-calendar.md) for calendar, audit and preview API contracts.

See [delivery estimate rules](delivery-estimate-rules.md) for the two-level destination, priority and preview contract.

Order detail may include the optional checkout delivery estimate captured at order creation. [Field semantics and Operations configuration](checkout-order-operations.md#delivery-estimates)

## 5. Inventory

### DTOs

- `InventoryFilter`
  - `variantId`
  - `warehouseId`
  - `productId`
  - `sku`
  - `keyword` (product name, variant name, SKU, or warehouse name)
  - `variantStatus`
  - `outOfStock`
  - `lowStock`
  - `lowStockThreshold`
- `InventoryListItemResponse` (used by the paginated inventory list)
  - `id`, `productId`, `productName`
  - `variantId`, `variantName`, `sku`
  - `warehouseId`, `warehouseName`
  - `onHand`, `reserved`, `available`
  - `updatedAt`, `version`
- `InventoryResponse` (used by variant, warehouse and detail endpoints)
  - `id`, `variantId`, `variantName`, `sku`
  - `warehouseId`, `warehouseName`
  - `onHand`, `reserved`, `available`
  - `updatedAt`, `version`
- `StockFilter`
  - `variantId`
  - `warehouseId`
  - `movementType`
- `StockMovementResponse`
  - `id`, `variantId`, `variantName`, `sku`
  - `warehouseId`, `warehouseName`
  - `movementType`, `quantity`
  - `referenceType`, `referenceId`, `note`
  - `beforeOnHand`, `beforeReserved`, `beforeAvailable`
  - `afterOnHand`, `afterReserved`, `afterAvailable`
  - `createdBy`, `createdAt`
- `AdjustStockRequest`
  - `variantId`: required
  - `warehouseId`: required
  - `quantity`: required, integer with a sign determined by `movementType`
  - `movementType`: required, one of `ADJUST`, `IMPORT`, `EXPORT`, `RETURN`
  - `note`: optional, max 500
- `ReserveStockRequest`
  - `variantId`: required
  - `warehouseId`: required
  - `quantity`: required, positive
  - `referenceType`: optional
  - `referenceId`: optional
  - `expiresAt`: optional

### GET `/api/v1/admin/inventories`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list inventory records
- Filters:
  - `variantId`, `warehouseId`, `productId`, `sku`, `keyword`, `variantStatus`, `outOfStock`, `lowStock`, `lowStockThreshold`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=updatedAt,desc`
- Response:
  - `ApiResponse<PagedResponse<InventoryListItemResponse>>`

### POST `/api/v1/admin/inventories/export`

Downloads the physical count workbook. Send JSON and request the response as a binary blob. Export requires effective `inventory.export` for `ADMIN` or `SUPER_ADMIN`. STAFF receives 403. A warehouse filter does not grant access.

| Mode | Body | Rows |
| --- | --- | --- |
| `TEMPLATE` | `{"mode":"TEMPLATE"}` | Empty workbook with instructions and column headers |
| `ALL` | `{"mode":"ALL"}` | All visible stock records |
| `FILTERED` | `{"mode":"FILTERED","filter":{"warehouseId":"<warehouse UUID>","lowStock":true}}` | Every matching stock record, using the list filters above, including matches beyond the current page |
| `SELECTED` | `{"mode":"SELECTED","inventoryIds":["<inventory UUID>"]}` | Exactly the distinct inventory row IDs from `InventoryListItemResponse.id` |

`filter` and `inventoryIds` are mutually exclusive and only accepted for the indicated modes. The list endpoint still accepts its existing paging and sort parameters. Export has no paging input and orders by inventory ID ascending. A missing, deleted or otherwise invisible selected row fails the entire download. Roles, IDs, and visibility are checked at the server. An empty filter result returns a workbook with headers and zero rows.

HTTP 200 returns `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet` with `Cache-Control: no-store`. The following response headers are exposed to allowed browser origins:

- `Content-Disposition` supplies the filename `inventory-count-<count_batch_code>.xlsx`.
- `X-Inventory-Row-Count` is the number of data rows.
- `X-Inventory-Warehouse-Count` is the number of distinct warehouse IDs in those rows. Each warehouse code/name is in the sheet.

| HTTP | Error |
| --- | --- |
| 400 | `BAD_REQUEST` for malformed JSON, UUID or mode |
| 401 / 403 | Authentication missing or actor lacks export access |
| 404 | `INVENTORY_NOT_FOUND` when any selected row is unavailable |
| 422 | `VALIDATION_ERROR` for incompatible or missing mode inputs, unknown variant status, or more than 10,000 supplied IDs |
| 422 | `INVENTORY_EXPORT_LIMIT_EXCEEDED` when the result exceeds 10,000 rows. Narrow the filter or select a smaller set. No partial workbook is returned. |

#### Workbook v1 contract for BE #118 and AW #67

- Sheet `Instructions`: cell A1 is `template_version` and B1 is text `1`. A2 is `count_batch_code` and B2 is a server-generated text UUID unique to each download. Keep this code when editing or retrying the same workbook. A3 is `exported_at_utc` and B3 is an ISO-8601 UTC timestamp for workbook generation. The download does not create an import batch in the database.
- Sheet `Inventory`, row 1 exact headers: `warehouse_code`, `warehouse_name`, `sku`, `inventory_id`, `variant_id`, `warehouse_id`, `on_hand`, `reserved`, `available`, `stock_version`, `counted_on_hand`, `reason`. Data starts at row 2. Codes, names, SKU, UUIDs and the decimal stock version are text cells to preserve zeros and precision. On-hand, reserved and available are numeric snapshots, with available computed as on-hand minus reserved.
- The operator fills `counted_on_hand` (absolute non-negative integer) and `reason` (text). Both start blank. A blank count is unfilled, while numeric `0` is a completed count of zero. The workbook does not prescribe import validation or reason requirements.
- For #118, resolve each row by warehouse code and SKU and cross-check its three IDs. `stock_version` comes from the inventory row at export. Use current database authorization, balances and versions in preview and confirmation. The worksheet snapshot is informational and can be edited by the file holder.
- Above the synchronous limit, a background export job would require a separate contract for queuing, result storage and download authorization.

#### Synchronous limit measurement

On 2026-12-03 in Codex Cloud (Temurin 17, MariaDB 11.4, Redis 7.2, 4 CPU quota), the HTTP integration fixture exported 5,000 variants across two warehouses, 10,000 rows total. Three complete downloads took 4,375 ms, 3,777 ms and 2,411 ms, with files of 525,068, 525,064 and 525,067 bytes. Each export used one data query and zero lazy entity fetches. At 10,001 matched rows, the API returned the limit error before generating a file.

The synchronous endpoint holds a bounded row projection, writes the sheet with a 100-row SXSSF window and buffers the compressed response before returning it. Keep the current limit at 10,000 rows based on this fixture. Larger exports are candidates for a background job. This test measures single downloads on synthetic data in the dev/test environment.

Reproduce with `bash ./mvnw -Dapi.version=1.44 -Dtest=InventoryExportIntegrationTest test` on a clean test environment with Docker.

### Physical count import

Routes are under `/api/v1/admin/inventories/count-imports`. The batch ID is the workbook v1 `count_batch_code`. The active `ADMIN` or `SUPER_ADMIN` who first uploads the code owns its job and files. Requests from other admins return 404. `STAFF` returns 403. Count imports require effective `inventory.write`. Authorization reads the current account and roles as well as the bearer token. A deleted warehouse is outside the allowed scope.

| Route | Request and response |
| --- | --- |
| `POST /count-imports` | Multipart field `file`. Returns 202 with a `QUEUED` job, or 200 with the existing job for an identical upload already processed. XLSX only. Limits are 10 MiB uploaded, 64 MiB expanded and 10,000 data rows. Invalid archive, workbook version, header, or an empty sheet returns 422. |
| `GET /count-imports/{batchId}` | Returns the job for polling and page reload. Includes `batchId`, `previewToken`, `status` and, after validation, `summary`. |
| `GET /count-imports/{batchId}/rows?page=0&size=50` | Returns a paged preview. Size is 1–200. Each line includes `source` with the Excel row number and parsed inputs, server `before` and proposed `after` balances, `delta`, and `errors[]` with `column` and `code`. |
| `POST /count-imports/{batchId}/commit` | JSON `{"previewToken":"<UUID>"}`. Commits a `READY` job and returns 200 with `COMMITTED`. A committed replay with the same token returns the same job. |
| `GET /count-imports/{batchId}/result` | Returns an XLSX attachment with the batch status and balances, or the per-row and per-column error details. `Content-Disposition` supplies the filename. |

Uploads stage parsed rows in MariaDB. The background worker validates them against a committed stock snapshot. It clears staging after validation and stores the preview and summary. While queued, rows, commit and result return 409. The final preview state is `READY` or `INVALID`. A job whose owner loses access before background validation can move to `FAILED` and be uploaded again after access is restored.

The API resolves the exact warehouse code and SKU, including leading zeros, then cross-checks the three IDs. Duplicate warehouse/SKU rows are all flagged. It validates the exported stock version against the current version. A missing count is an error. Numeric zero is valid. Counts must be non-negative numeric integers that fit a signed 32-bit value. The reason is text up to 500 characters and is required when the count changes stock. Excel formulas in inputs are rejected. The uploaded balance snapshots are informational and the API calculates preview and delta from database values. The summary counts increases, decreases, unchanged rows and rows with errors. Balance totals cover valid rows.

Confirmation rechecks active admin access, warehouse scope, pair identity, inventory version and reserved balances while holding ordered inventory row locks. The server treats the count as absolute on-hand stock, keeps reserved constant and skips unchanged rows. A stale pair transitions the entire batch to `CONFLICT` and returns HTTP 409 `CONCURRENT_MODIFICATION` with the job in `data`. Repeating that confirmation returns the same conflict. Download the report and use a fresh export to review current stock. When correcting other errors, the owner can re-upload edited bytes for the same uncommitted batch once the preview finishes. This produces a new token. Confirming an obsolete token returns 409. A committed batch rejects edited bytes.

Each changed row writes an `ADJUST` movement with signed delta, `referenceType=INVENTORY_COUNT`, the batch ID in `referenceId`, optional `sourceRow` on movement reads, the current actor and the uploaded reason. The batch status, stock rows and movements commit in one transaction. If a database write fails, the prior ready preview remains available for retry. Existing movement producers leave `sourceRow` unset.

### GET `/api/v1/admin/inventories/variant/{variantId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: inventory levels for one variant across warehouses
- Response:
  - `ApiResponse<List<InventoryResponse>>`

### GET `/api/v1/admin/inventories/warehouse/{warehouseId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: inventory levels inside one warehouse
- Response:
  - `ApiResponse<List<InventoryResponse>>`

### GET `/api/v1/admin/inventories/variant/{variantId}/warehouse/{warehouseId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: inventory detail for one variant in one warehouse
- Response:
  - `ApiResponse<InventoryResponse>`

### GET `/api/v1/admin/inventories/movements`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: stock movement history
- Filters:
  - `variantId`, `warehouseId`, `movementType`
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
  - repository query orders by `createdAt DESC`
- Response:
  - `ApiResponse<PagedResponse<StockMovementResponse>>`

### POST `/api/v1/admin/inventories/adjust`

Requires `ADMIN` or `SUPER_ADMIN`. The variant and warehouse must already have an inventory row. Send the UUIDs, the movement type, an integer quantity, and an optional note of up to 500 characters.

```json
{
  "variantId": "ab5ea33c-bc9e-4ea1-a4f4-ed46ce6a84f7",
  "warehouseId": "5216697a-a03f-4632-acea-5a7dd1f96141",
  "movementType": "ADJUST",
  "quantity": -2,
  "note": "Physical recount"
}
```

| Movement type | Request and movement quantity | Effect on `onHand` |
| --- | --- | --- |
| `ADJUST` | Signed, nonzero delta | Adds the delta |
| `IMPORT` | Positive | Increases by quantity |
| `EXPORT` | Positive | Decreases by quantity |
| `RETURN` | Positive | Increases by quantity |

HTTP 200 returns `ApiResponse<StockMovementResponse>` with the before and after values of `onHand`, `reserved`, and `available`. Manual adjustments keep `reserved` constant and may reduce `onHand` to exactly `reserved`. To hold or release stock, use the reservation endpoints.

| HTTP | Error |
| --- | --- |
| 400 | `BAD_REQUEST` for malformed payloads, quantities outside the signed 32-bit JSON integer format, or invalid enum names such as `ADJUSTMENT`. Numeric enum ordinals are rejected |
| 401 / 403 | Authentication required or role lacks write access |
| 404 | `PRODUCT_VARIANT_NOT_FOUND`, `WAREHOUSE_NOT_FOUND` or `INVENTORY_NOT_FOUND` |
| 409 | `CONCURRENT_MODIFICATION` for optimistic lock conflicts or `CONFLICT` for a database constraint conflict |
| 422 | `VALIDATION_ERROR` for invalid quantity, unsupported movement type, resulting on-hand overflow, or DTO validation failure. `INVENTORY_NOT_ENOUGH` if the resulting on-hand stock would fall below reserved stock |

The inventory reads expose a per-pair `version`. Compare that value for the same variant and warehouse to detect committed stock changes between reads. Adjustments, holds, releases, order fulfillment and returns all advance the version when they change stock. The inventory update and its movement commit together.

### GET `/api/v1/admin/inventories/reservations`

- `ADMIN` and `SUPER_ADMIN` need effective GLOBAL `inventory.reservations`. For them, `warehouseId` is an optional filter and historical rows with a null warehouse can be returned.
- `STAFF` can read reservations in active assigned warehouses with effective `inventory.reservations`. Omit `warehouseId` to query all eligible warehouses. With a filter, an out-of-scope, missing or inactive warehouse returns 403. Having no eligible warehouse also returns 403. A malformed UUID returns 400. Historical rows with a null warehouse are outside STAFF scope.
- SELECT and COUNT use the same warehouse predicate and database snapshot. A valid, authorized filter with no matching reservations returns 200 with empty `items` and the matching pagination metadata.
- `GET /api/v1/admin/permissions/me/reservation-warehouses` returns `data.global` and `data.warehouseIds`. The active warehouse IDs populate the Reservations filter. The same global or scoped permission is required. After a 403, clear the currently displayed Reservations results. Stock writes continue to require `inventory.write`.
- Filters (all optional and combined with AND): `orderId`, `warehouseId`, `variantId` (UUIDs), and `status`.
- Status values: `ACTIVE` corresponds to the stored `PENDING` state. `RELEASED`, `EXPIRED`, and `CANCELLED` keep their stored meanings. Fulfillment and release both write `RELEASED`, so `FULFILLED` is unsupported and returns 400.
- Pagination: zero-based `page`, default `size=20`. Sort by `createdAt` or `id`, default `createdAt,desc` with `id,desc` as a tie-breaker.
- Response: `ApiResponse<PagedResponse<AdminReservationResponse>>` with `id`, `orderId`, `orderCode`, `variantId`, `variantSku`, `variantName`, `warehouseId`, `warehouseName`, `quantity`, `status`, `expiresAt`, and `createdAt`.
- The list contains `ORDER` references. Unmatched manual references have a null `orderId`. Older records may have a null warehouse. `expiresAt` is null for durable holds. Empty or out-of-range pages with a supported offset return 200 with an empty `items` array and pagination metadata. Offsets above 2147483647 (page × effective page size) return 400 `BAD_REQUEST`.

### POST `/api/v1/admin/inventories/reserve`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create manual reservation record
- Request body:
  - `ReserveStockRequest`
- Response:
  - `ApiResponse<InventoryReservation>`
- Stable scalar fields on the current returned entity:
  - `id`
  - `referenceType`
  - `referenceId`
  - `quantity`
  - `status`
  - `expiresAt`
  - `createdAt`
  - `createdBy`
  - `updatedAt`
  - `updatedBy`
- Note:
  - the controller returns the JPA entity directly, not a dedicated DTO
  - nested `variant` and `warehouse` objects should not be treated as a stable contract

### POST `/api/v1/admin/inventories/release`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: release reservations by reference
- Request params:
  - `referenceType`
  - `referenceId`
- Response:
  - `ApiResponse<Void>`

---

## 6. Warehouse

### DTOs

- `WarehouseResponse`
  - `id`, `name`, `code`, `location`, `status`, `createdAt`
  - pickup profile: `pickupAddress`, `pickupShortAddress`, `pickupContactName`, `pickupContactPhone`, `pickupLat`, `pickupLng`
- `CreateWarehouseRequest`
  - `name`: required, max 100
  - `code`: required, max 50, pattern `^[A-Za-z0-9_-]+$`
  - `location`: optional, max 255
  - an incomplete pickup profile may be saved. Provide both coordinates or neither.
- `UpdateWarehouseRequest`
  - partial update version of:
  - `name`, `location`, `status`, and pickup profile fields

### GET `/api/v1/admin/warehouses`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list warehouses
- Soft-delete behavior:
  - soft-deleted warehouses are excluded by default
- Filters:
  - `status`, `isDeleted`, `includeDeleted`
- Response:
  - `ApiResponse<List<WarehouseResponse>>`

### GET `/api/v1/admin/warehouses/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get warehouse by ID
- Soft-delete behavior:
  - a soft-deleted warehouse returns `WAREHOUSE_NOT_FOUND`
- Response:
  - `ApiResponse<WarehouseResponse>`

### POST `/api/v1/admin/warehouses`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create warehouse
- Request body:
  - `CreateWarehouseRequest`
- Current HTTP status:
  - `200 OK`
- Response:
  - `ApiResponse<WarehouseResponse>`

### PATCH `/api/v1/admin/warehouses/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Omit `pickupAddress` to leave it unchanged. Send `null` or blank text to clear it.
- Omit both coordinate fields to keep them when the normalized pickup address is unchanged. Send both as `null` to clear the pair. Send two decimals to set the pair, with latitude in `[-90, 90]` and longitude in `[-180, 180]`. Sending one field or mixing a decimal with `null` returns `422 VALIDATION_ERROR`.
- Changing the normalized pickup address clears the coordinates, including any pair echoed by older clients. To set the pin for a new address in the same request, send both decimals and `pickupCoordinatesVerified: true` after the operator confirms the pin belongs to that address. This flag records the operator's confirmation for the request only. Changing contact details or the short display label leaves the pin unchanged when coordinates are omitted.
- An active warehouse can be saved with an incomplete pickup profile. Null pickup fields are omitted in the standard warehouse response. AhaMove marks an incomplete selected warehouse with `pickupWarehouse` in `missingQuoteFields` and blocks new quotes and bookings.
- Changing the status to `INACTIVE` returns `409 CONFLICT` when any carrier integration still references the warehouse as its default pickup. The error message lists the affected carrier codes so an admin can change or clear the reference first.
- Response: `ApiResponse<WarehouseResponse>`

### DELETE `/api/v1/admin/warehouses/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Soft-deletes the warehouse. Returns the same `409 CONFLICT` with affected carrier codes if it is still selected as a default pickup.
- Response: `ApiResponse<Void>`

---

## 7. Order

> **Issue #53 design review:** The order/customer snapshot distinction, legacy-order fallback, PII access rules, and shipment-cost semantics are documented in [Order Management Contract and Safe Migration Proposal](order-management-contracts-proposal.md). Issue #54 adds the order-time identity snapshot while preserving the current profile summary as separate fields.

### DTOs

- `OrderAdminFilter`
  - `keyword` (order code, order-time customer name/email, current active customer name/email)
  - `customerId`, `status`, `paymentStatus`, `paymentMethod`, `shipmentStatus`
  - `createdFrom`, `createdTo` (inclusive ISO date-time bounds; Admin Web converts the browser-local picker value to UTC before sending)
- `AdminOrderListItemResponse`
  - `id`, `orderCode`
  - `customerId`, `customerNameSnapshot`, `customerEmailSnapshot`, `customerSnapshotAvailable`
  - `customerName`, `customerEmail`, `currentCustomerProfileAvailable` (active profile summary only)
  - `status`, `paymentMethod`, `paymentStatus`
  - `paymentStatus` may be `PARTIALLY_REFUNDED` after a confirmed partial refund
  - `shipmentStatus`, `carrier`, `trackingNumber`, `attention`, `attentionReason`
  - `totalItems`, `totalAmount`
  - `createdAt`
- `OrderResponse`
  - `id`, `orderCode`, `customerId`, `customerNameSnapshot`, `customerEmailSnapshot`, `customerSnapshotAvailable`
  - `currentCustomerName`, `currentCustomerEmail`, `currentCustomerProfileAvailable` (Admin detail; profile values are null and availability false when profile is unavailable)
  - `status`, `paymentMethod`, `paymentStatus`
  - `paymentStatus` may be `PARTIALLY_REFUNDED` after a confirmed partial refund
  - `receiverName`, `receiverPhone`
  - `shippingStreet`, `shippingWard`, `shippingDistrict`, `shippingCity`, `shippingPostalCode`
  - `carrierId`, `carrierCode`, `carrierName`, `carrierProviderType`
  - `subTotal`, `discountAmount`, `shippingFee`, `totalAmount`
  - `voucherCode`, `customerNote`
  - `items`
  - `createdAt`
- `OrderItemResponse`
  - `id`, `variantId`, `productName`, `variantName`, `sku`, `productImageUrl`
  - `unitPrice`, `salePrice`, `quantity`, `lineTotal`

### GET `/api/v1/admin/orders`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list orders
- Filters:
  - `keyword`, `customerId`, `status`, `paymentStatus`, `paymentMethod`, `shipmentStatus`, `createdFrom`, `createdTo`
  - Keyword search covers order code and approved order-time/current customer name and email fields. Phone numbers are not searched.
  - `createdFrom` and `createdTo` are inclusive. If both are supplied, `createdFrom` must not be later than `createdTo`.
  - Shipment status is matched against the order's shipment using an existence predicate.
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
  - allowed sort fields: `orderCode`, `status`, `createdAt`, `totalAmount`; default `createdAt DESC`
  - unsupported sort fields return a validation error
- Response:
  - `ApiResponse<PagedResponse<AdminOrderListItemResponse>>`
  - Snapshot fields describe checkout time. `customerName` and `customerEmail` describe the current active profile only; they are null when it is soft-deleted. Legacy orders return `customerSnapshotAvailable: false` and null snapshot values. The list keeps deleted customers' order history visible and does not call the Customer API per row.
  - Shipment summaries and item totals are loaded in page-sized batch queries; no per-order endpoint calls are required.
  - `attention` is derived from existing payment/order/shipment state and may be `REFUND_REQUIRED`, `PAYMENT_FAILED`, `READY_TO_SHIP`, `DELIVERY_FAILED`, `RETURNED_HANDLING`, or `DELIVERED_AWAITING_COMPLETION`. `REFUND_REQUIRED` means a cancelled order has received payment and Admin must reconcile and refund it manually. `attentionReason` is a display explanation. These fields do not persist or mutate order state.
  - `trackingNumber` and carrier details are available to STAFF, ADMIN, and SUPER_ADMIN through this existing admin-only endpoint; no additional customer PII is included.

### GET `/api/v1/admin/orders/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get order by ID
- Response:
  - `ApiResponse<OrderResponse>`
- Order/carrier note:
  - when the customer selected a checkout carrier, the order response includes a persisted carrier snapshot
  - shipment creation may reuse this snapshot if the admin shipment request omits both `carrierId` and `carrier`

### GET `/api/v1/admin/orders/code/{orderCode}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get order by order code
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/admin/orders/{id}/confirm`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: confirm order
- Status transition note:
  - COD: `PENDING -> CONFIRMED`; payment remains `PENDING` until explicit collection
  - Online: `AWAITING_PAYMENT -> CONFIRMED` only when `paymentStatus=PAID`
  - Online unpaid orders cannot be confirmed or fulfilled
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/admin/orders/{id}/process`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: move order to processing
- Status transition note:
  - `CONFIRMED -> PROCESSING`
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/admin/orders/{id}/deliver`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: mark order delivered
- Status transition note:
  - `SHIPPED -> DELIVERED`
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/admin/orders/{id}/complete`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: complete order and commit reserved stock
- Status transition note:
  - `DELIVERED -> COMPLETED`
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/admin/orders/{id}/cancel`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create or return the durable order/shipment cancellation operation. The operation is idempotent per order and a repeated request never calls the provider again.
- Request body:
  - `CancelOrderRequest`: `reason` required, max 500
- Provider outcomes:
  - `CONFIRMED`: order becomes `CANCELLED`, shipment records the cancellation event, and reservations are released once
  - `UNKNOWN` or `PENDING`: order remains active until an admin reconciles the provider outcome
  - `REJECTED`: order remains active
- A paid order is not automatically refunded. Delivered orders require a return/refund workflow. In-transit cancellation requires explicit carrier interception capability.
- Response:
  - `ApiResponse<CancellationOperationResponse>`

### GET `/api/v1/admin/orders/{id}/cancellation`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: return the persisted cancellation operation or `null` if none exists
- Response:
  - `ApiResponse<CancellationOperationResponse>`

### POST `/api/v1/admin/orders/{id}/cancellation/reconcile`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: manually resolve a pending or unknown provider cancellation after verifying the carrier state
- Request body:
  - `ReconcileCancellationRequest`: `confirmed` and required `note` (max 500)
- Response:
  - `ApiResponse<CancellationOperationResponse>`

---

### Return policy configuration

Product and category create/update accept optional returnPolicy values STANDARD, SEALED_ONLY, REVIEW_REQUIRED, and CUSTOMIZED_FINAL_SALE. Checkout snapshots the strictest configured policy across the product and its active catalog categories. If no policy is configured, discretionary returns require review. Product faults, missing items, and fulfilment errors may still be submitted.

### Reserve an exchange variant

- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/exchanges accepts orderItemId, variantId, warehouseId, quantity, and optional historicalPriceEvidence. Supply an Idempotency-Key header.
- The replacement must be another variant of the same product. Checkout snapshots establish historical base-price equality. If the snapshot cannot establish the price, an administrator must supply historical evidence. A known price mismatch returns DIFFERENT_PRICE.
- A successful inventory hold expires after 48 hours. Insufficient stock returns WAITING_CUSTOMER_CHOICE. Expiration releases inventory without cancelling the return.
- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/exchanges/{exchangeId}/cancel releases the hold. POST /api/v1/admin/orders/{orderId}/returns/{returnId}/exchanges/{exchangeId}/replacement creates a linked CONFIRMED replacement order after a passing inspection using the locked, unexpired reservation. A retry returns the same replacement. The order has paymentMethod EXCHANGE, paymentStatus NOT_REQUIRED, and a zero sales total.

### Prepare a return refund

POST /api/v1/admin/orders/{orderId}/returns/{returnId}/refund prepares a PENDING refund for an inspected return. It computes the amount from persisted checkout net line amounts and inspected quantities, reserves the amount against the original payment, and returns the same refund on replay. Original shipping is included for a single full-order shop-fault return. Partial returns retain the original shipping fee. A missing checkout snapshot or an unallocated historical refund returns RETURN_REFUND_REVIEW_REQUIRED. Settlement of these linked refunds requires verified confirmation and cannot use the legacy mark-complete endpoint.

### Return decisions

- Requires ADMIN or SUPER_ADMIN and an Idempotency-Key header per action.
- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/verify-delivery accepts reason and deliveredAt in UTC. It checks the 14-day window against the original request time.
- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/approve and /reject accept a reason. Approval requires a requested return. Rejection is allowed before approval.
- A successful decision records the authenticated actor, reason, time, previous status, and resulting status. A retry with the same key and details does not append a second decision.
- These decisions update only the return record. The forward shipment and original payment remain intact.
- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/receive records the final receipt quantities for an approved return, a note, and optional carrier, trackingNumber, trackingAt and evidenceReference. Non-received quantities become claimable again.
- POST /api/v1/admin/orders/{orderId}/returns/{returnId}/inspect records restock and damaged quantities for every received line. Supply warehouseId only when restocking. The inventory changes and inspection record commit together, and a matching retry does not increase stock again.


## 8. Payment

### DTOs

- `PaymentFilter`
  - `method`
  - `status`
  - `orderCode`
  - `dateFrom`
  - `dateTo`
- `PaymentResponse`
  - `id`, `orderId`, `orderCode`, `paymentCode`
  - `method`, `status`, `amount`, `paidAt`, `createdAt`
  - `transactions`
- `TransactionResponse`
  - `id`, `transactionCode`, `status`, `amount`
  - `method`, `provider`, `providerTxnId`
  - `referenceType`, `referenceId`, `note`
  - `createdBy`, `createdAt`
- `MomoPaymentConfigRequest`
  - partial update request for MoMo integration settings
  - `enabled`: optional boolean
  - `environment`: optional string
  - `partnerCode`, `accessKey`, `secretKey`: optional plain-text inputs
    - sending a non-null value replaces the stored secret
    - sending blank text clears the stored secret in DB
    - these fields are write-only and are never returned by the API
  - `createUrl`, `redirectUrl`, `ipnUrl`, `requestType`, `lang`: optional strings
  - `connectTimeoutMs`, `readTimeoutMs`: optional integers, must be `> 0` when provided
- `MomoPaymentConfigResponse`
  - `provider`
  - `managedInDatabase`: `true` when a `payment_configs` row exists for `MOMO`
  - `enabled`, `environment`
  - `hasPartnerCode`, `hasAccessKey`, `hasSecretKey`
    - indicate whether an effective secret exists either in DB or env fallback
    - raw secret values are never returned
  - `createUrl`, `redirectUrl`, `ipnUrl`, `requestType`, `lang`
  - `connectTimeoutMs`, `readTimeoutMs`
- `PaypalPaymentConfigRequest`
  - partial update request for PayPal integration settings
  - `enabled`: optional boolean
  - `environment`: optional string
  - `clientId`, `clientSecret`: optional plain-text inputs
    - sending a non-null value replaces the stored secret
    - sending blank text clears the stored secret in DB
    - these fields are write-only and are never returned by the API
  - `baseUrl`, `returnUrl`, `cancelUrl`, `webhookId`, `currency`: optional strings
  - `brandName`, `locale`, `userAction`, `paymentMethodPreference`, `shippingPreference`: optional strings
  - `conversionRateVndToUsd`: optional decimal, must be `> 0` when provided
  - `connectTimeoutMs`, `readTimeoutMs`: optional integers, must be `> 0` when provided
- `PaypalPaymentConfigResponse`
  - `provider`
  - `managedInDatabase`: `true` when a `payment_configs` row exists for `PAYPAL`
  - `enabled`, `environment`
  - `hasClientId`, `hasClientSecret`
    - indicate whether an effective secret exists either in DB or env fallback
    - raw secret values are never returned
  - `baseUrl`, `returnUrl`, `cancelUrl`, `webhookId`, `currency`
  - `brandName`, `locale`, `userAction`, `paymentMethodPreference`, `shippingPreference`
  - `conversionRateVndToUsd`, `conversionRateSource` (`ADMIN_CONFIG` or `ENVIRONMENT_FALLBACK`)
  - `connectTimeoutMs`, `readTimeoutMs`

### GET `/api/v1/admin/payments`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list payments
- Filters:
  - `method`, `status`, `orderCode`, `dateFrom`, `dateTo`
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
- Response:
  - `ApiResponse<PagedResponse<PaymentResponse>>`
- List payload note:
  - list mapping omits `transactions`

### GET `/api/v1/admin/payments/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get payment by ID
- Response:
  - `ApiResponse<PaymentResponse>`

### GET `/api/v1/admin/payments/code/{code}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get payment by payment code
- Response:
  - `ApiResponse<PaymentResponse>`

### GET `/api/v1/admin/payments/order/{orderId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get payment by order ID
- Response:
  - `ApiResponse<PaymentResponse>`

### POST `/api/v1/admin/payments/order/{orderId}/complete`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: explicitly confirm COD collection; records `referenceType=COD_COLLECTION` and the authenticated actor in `createdBy`
- Response:
  - `ApiResponse<PaymentResponse>`

### GET `/api/v1/admin/payments/{id}/transactions`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list transaction trail for a payment
- Response:
  - `ApiResponse<List<TransactionResponse>>`

### GET `/api/v1/admin/payments/integration/momo`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get the effective MoMo integration configuration used at runtime
- Runtime behavior:
  - provider runtime resolves config from DB first
  - when DB config or a field inside it is missing, the backend falls back to `app.payment.momo.*`
  - secrets are never returned; UI must rely on `has*` flags
- Response:
  - `ApiResponse<MomoPaymentConfigResponse>`

### PUT `/api/v1/admin/payments/integration/momo`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create or update MoMo integration configuration stored in `payment_configs`
- Request body:
  - `MomoPaymentConfigRequest`
- Validation/runtime notes:
  - partial update only; omitted fields are left unchanged
  - when `enabled=true`, the backend validates that the effective config is complete after merge with env fallback
  - invalid/blank required effective config yields:
    - `PAYMENT_CONFIG_MISSING` (409/business error path)
  - disabled provider can still be saved with incomplete data
- Response:
  - `ApiResponse<MomoPaymentConfigResponse>`

### GET `/api/v1/admin/payments/integration/paypal`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get the effective PayPal integration configuration used at runtime
- Runtime behavior:
  - provider runtime resolves config from DB first
  - when DB config or a field inside it is missing, the backend falls back to `app.payment.paypal.*`
  - secrets are never returned; UI must rely on `has*` flags
- Response:
  - `ApiResponse<PaypalPaymentConfigResponse>`

### PUT `/api/v1/admin/payments/integration/paypal`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create or update PayPal integration configuration stored in `payment_configs`
- Request body:
  - `PaypalPaymentConfigRequest`
- Validation/runtime notes:
  - partial update only; omitted fields are left unchanged
  - when `enabled=true`, the backend validates that the effective config is complete after merge with env fallback
  - invalid/blank required effective config yields:
    - `PAYMENT_CONFIG_MISSING` (409/business error path)
  - disabled provider can still be saved with incomplete data
- Response:
  - `ApiResponse<PaypalPaymentConfigResponse>`
- UI note:
  - `conversionRateVndToUsd` is the platform-managed number of VND per USD. The backend snapshots it with each initiated PayPal payment; `conversionRateSource` identifies its effective configuration source.

- Customer-flow compatibility note:
  - these endpoints change only the admin configuration surface and the runtime config source
  - customer checkout, payment initiation, redirect, callback, webhook, and capture flows are unchanged at the API-contract level

---

## 9. Shipment

### DTOs

- `ShipmentFilter`
  - `orderId`
  - `orderCode`
  - `carrierId`
  - `carrier`
  - `status`
  - `dateFrom`
  - `dateTo`
- `ShipmentResponse`
  - `id`, `orderId`, `orderCode`, `shipmentCode`
  - `carrierId`, `carrierCode`, `carrierProviderType`
  - `carrier`, `carrierShipmentId`, `trackingNumber`
  - `providerStatus`, `providerTrackingUrl`, `status`
  - `estimatedDeliveryDate`, `deliveredAt`
  - `shippingFee`, `note`
  - `bookingStatus`, `bookingAttemptKey`
  - `estimatedCarrierCost`, `carrierCost`
  - `overrideReasonCode`, `overrideNote`
  - `overrideFromCarrierId`, `overrideToCarrierId`
  - `overrideActor`, `overrideAt`
  - `events`
  - `createdAt`, `updatedAt`
  - `shippingFee` is the current legacy shipment field; its historical/business meaning is not established as carrier cost. See the Issue #53 proposal before using it as such.
- `ShipmentEventResponse`
  - `id`, `status`, `location`, `description`, `eventTime`
- `CreateShipmentRequest`
  - `orderId`: required
  - `useManualCarrier`: optional, selects internal-only manual fulfillment instead of reusing the checkout carrier
  - `carrierId`: optional
  - `carrier`: optional, max 100
  - resolution order:
    - explicit `carrierId` from request
    - otherwise `carrierId` already stored on the order from customer checkout
    - otherwise explicit free-text `carrier` from request
    - otherwise free-text `carrierName` already stored on the order
  - validation fails only when neither the request nor the order provides a carrier selection
  - when an effective `carrierId` is available, the backend resolves the configured carrier provider and may generate `trackingNumber` / `carrierShipmentId`
  - when only free-text `carrier` is available, manual shipment mode is used
  - `trackingNumber`: optional, max 200
  - `estimatedDeliveryDate`: optional
  - `shippingFee`: optional, decimal >= 0
  - `estimatedCarrierCost`: optional estimate, decimal >= 0; null means not recorded
  - `overrideReasonCode`: required when changing a saved checkout carrier; ADMIN/SUPER_ADMIN only
  - `overrideNote`: optional max 500; required when reason is `OTHER`
  - `note`: optional, max 500
- `UpdateShipmentRequest`
  - partial update version of:
  - `carrierId`, `carrier`, `trackingNumber`, `estimatedDeliveryDate`, `shippingFee`, `note`
  - `estimatedCarrierCost`, `carrierCost`: optional, decimal >= 0; actual cost is recorded only after confirmation
- `UpdateShipmentStatusRequest`
  - `status`: required
  - `location`: optional, max 255
  - `description`: required, max 500
  - `eventTime`: optional
- `CancelProviderShipmentRequest`
  - `reason`: required, max 500

### POST `/api/v1/admin/shipments`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: create shipment for an order
- A provider-backed shipment and its `PENDING` booking attempt are committed before the provider call. Unconfirmed provider outcomes are returned with `bookingStatus=UNKNOWN`; do not submit another shipment for that order.
- Carrier overrides require an active carrier and a controlled reason; the actor and old/new carrier IDs are audited. STAFF may use the checkout snapshot but cannot override it.
- Backward compatibility:
  - legacy manual flow using free-text `carrier` remains supported
  - provider-backed flow is enabled by passing `carrierId`
  - if the order already stores a selected carrier from customer checkout, admin may omit both `carrierId` and `carrier` and let the service reuse the order snapshot
- Request body:
  - `CreateShipmentRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<ShipmentResponse>`

### GET `/api/v1/admin/shipments/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get shipment by ID
- Response:
  - `ApiResponse<ShipmentResponse>`

### GET `/api/v1/admin/shipments/order/{orderId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get shipment by order ID
- Response:
  - `ApiResponse<ShipmentResponse>`

### GET `/api/v1/admin/shipments`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list shipments
- Filters:
  - `orderId`, `orderCode`, `carrierId`, `carrier`, `status`, `dateFrom`, `dateTo`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,asc`
- Response:
  - `ApiResponse<PagedResponse<ShipmentResponse>>`
- List payload note:
  - list mapping omits `events`

### PATCH `/api/v1/admin/shipments/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: partial update shipment details
- Request body:
  - `UpdateShipmentRequest`
- Response:
  - `ApiResponse<ShipmentResponse>`

### PATCH `/api/v1/admin/shipments/{id}/status`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: advance shipment status and record event
- Request body:
  - `UpdateShipmentStatusRequest`
- Response:
  - `ApiResponse<ShipmentResponse>`

### POST `/api/v1/admin/shipments/{id}/provider/sync`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: fetch the latest shipment/order state from the configured carrier provider and update the internal shipment timeline idempotently
- Response:
  - `ApiResponse<ShipmentResponse>`

### POST `/api/v1/admin/shipments/{id}/provider/cancel`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: requests cancellation of the order and shipment through the durable cancellation workflow; it does not retry an existing pending or unknown operation
- Request body:
  - `CancelProviderShipmentRequest`
- Response:
  - `ApiResponse<CancellationOperationResponse>`

### POST `/api/v1/admin/shipments/{id}/booking/reconcile`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: look up an uncertain booking when the provider adapter supports lookup; retry only after confirmed absence and provider idempotency support. Otherwise retain `UNKNOWN` for manual recovery.
- Response: `ApiResponse<ShipmentResponse>`
- No current provider adapter declares lookup or idempotency support, so current AhaMove and Mock unknown outcomes require manual reconciliation.

### AhaMove shipment integration notes

- The current real-provider integration is `AHAMOVE`
- Shipment create flow uses:
  - `POST /v3/accounts/token`
  - `POST /v3/orders`
- AhaMove token auth request body must use provider field names:
  - `mobile`
  - `api_key`
- Do not send `apiKey` to AhaMove auth; `apiKey` is only the internal admin API field name used by this backend when saving carrier secrets.
- Shipment tracking sync uses:
  - `GET /v3/orders/{order_id}`
  - `GET /v3/orders/{order_id}/shared-link`
- Cancellation uses:
  - `DELETE /v3/orders/{order_id}`
  - fallback `DELETE /v3/orders/tracks` when only tracking number is available
- Public webhook endpoint:
  - `POST /api/v1/shipments/webhook/ahamove`
- Internal status mapping:
  - `IDLE`, `ASSIGNING` -> `PENDING`
  - `ACCEPTED` -> `PICKING`
  - `IN_PROCESS` -> `IN_TRANSIT`
  - `COMPLETING` -> `OUT_FOR_DELIVERY`
  - `COMPLETED` -> `DELIVERED`
  - `CANCELLED`, path failure -> `FAILED`
  - `IN_RETURN`, `RETURNED` -> `RETURNED`
- Pickup location behavior:
  - AhaMove may resolve pickup data from the managed warehouse selected by `pickupWarehouseId` on the carrier integration.
  - Existing typed carrier pickup fields remain the normal fallback while legacy data is migrated server-side.

---

## 10. Invoice

### DTOs

- `InvoiceFilter`
  - `invoiceCode`
  - `orderCode`
  - `status`
  - `dateFrom`
  - `dateTo`
- `InvoiceResponse`
  - `id`, `invoiceCode`, `status`, `issuedAt`, `dueDate`, `notes`
  - `orderId`, `orderCode`, `paymentMethod`, `paymentStatus`, `paidAt`
  - `customerName`, `customerEmail`, `customerPhone`
  - `billingStreet`, `billingWard`, `billingDistrict`, `billingCity`, `billingPostalCode`
  - `items`
  - `subTotal`, `discountAmount`, `shippingFee`, `totalAmount`, `voucherCode`
  - `createdAt`
  - `status`: `ISSUED`, `PAID`, `PARTIALLY_REFUNDED`, `REFUNDED`, `VOIDED`
- `InvoiceItemResponse`
  - `variantId`, `productName`, `variantName`, `sku`
  - `unitPrice`, `salePrice`, `effectivePrice`
  - `quantity`, `lineTotal`
- `UpdateInvoiceStatusRequest`
  - `status`: `VOIDED` only; payment/refund statuses are set by confirmed settlement events
  - `notes`: required void reason, max 1000

### POST `/api/v1/admin/invoices/order/{orderId}/generate`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: generate an invoice for an order. The initial status reflects the current confirmed payment state.
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<InvoiceResponse>`

### GET `/api/v1/admin/invoices/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get invoice by ID
- Response:
  - `ApiResponse<InvoiceResponse>`

### GET `/api/v1/admin/invoices/order/{orderId}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get invoice by order ID
- Response:
  - `ApiResponse<InvoiceResponse>`

### GET `/api/v1/admin/invoices/code/{invoiceCode}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get invoice by invoice code
- Response:
  - `ApiResponse<InvoiceResponse>`

### GET `/api/v1/admin/invoices`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list invoices
- Filters:
  - `invoiceCode`, `orderCode`, `status`, `dateFrom`, `dateTo`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=issuedAt,desc`
- Response:
  - `ApiResponse<PagedResponse<InvoiceResponse>>`
- List payload note:
  - list mapping includes a reduced invoice shape and omits `items`

### PATCH `/api/v1/admin/invoices/{id}/status`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: void an `ISSUED` invoice with a reason. `PAID`, refund, and `VOIDED` states are not manually writable.
- Request body:
  - `UpdateInvoiceStatusRequest`
- Response:
  - `ApiResponse<InvoiceResponse>`

---

## 11. User

Manages **system users only** — STAFF, ADMIN, SUPER_ADMIN. CUSTOMER accounts are
created via the public `/auth/register` flow and managed under
`/api/v1/admin/customers` (see section 17). The list, detail, create and update
endpoints all reject CUSTOMER-only accounts:

- `GET /api/v1/admin/users` and `GET /api/v1/admin/users/{id}` exclude users
  whose only role is CUSTOMER (a system-role guard is applied via `UserSpecification`).
- `POST /api/v1/admin/users` and `PATCH /api/v1/admin/users/{id}` reject any
  request whose `roles` set contains `CUSTOMER`.
- `AdminUserFilter.role` only accepts STAFF / ADMIN / SUPER_ADMIN; passing
  `CUSTOMER` returns `BAD_REQUEST`.

### DTOs

- `AdminUserFilter`
  - `keyword`: free-text, matched against `email`, `firstName`, `lastName`, `phoneNumber`
  - `email`: partial, case-insensitive
  - `phoneNumber`: partial match
  - `status`: `UserStatus` (`ACTIVE`, `INACTIVE`, `LOCKED`)
  - `role`: `RoleName`, restricted to `STAFF`, `ADMIN`, `SUPER_ADMIN` — `CUSTOMER` is rejected
  - `isDeleted`: optional — `false` = active only (default), `true` = deleted only
  - `includeDeleted`: optional — `true` returns both active and deleted rows
- `CreateUserRequest`
  - `email`: required, valid email, max 255
  - `password`: required, 8-64 chars, at least one lowercase letter, one uppercase letter, and one digit
  - `firstName`: required, max 100
  - `lastName`: optional, max 100
  - `phoneNumber`: optional, `@PhoneNumber`
  - `roles`: required non-empty set of `RoleName`, restricted to `STAFF`, `ADMIN`, `SUPER_ADMIN`
  - `reason`: required for creation with role assignment
- `UpdateUserRequest`
  - all fields optional — partial update
  - `firstName`: max 100
  - `lastName`: max 100
  - `phoneNumber`: `@PhoneNumber`; uniqueness enforced server-side
  - `status`: `UserStatus`
  - `roles`: replace assigned roles. Must be non-empty when provided. `CUSTOMER` is rejected.
  - `reason`: required when the request changes the role set or status
  - `permissionVersion`: optional version from the role preview. A stale version returns `409 CONCURRENT_MODIFICATION`.
  - **Not updatable** here: `email`, `password`. Update these via dedicated flows.
- `UserResponse`
  - `id`, `email`, `firstName`, `lastName`, `phoneNumber`
  - `status`, `roles`, `createdAt`
  - never exposes `passwordHash` or token fields

### Access

- All endpoints in this section require `ADMIN` or `SUPER_ADMIN`.
- `STAFF` and `CUSTOMER` are rejected with `403 FORBIDDEN`.

### Pagination & sorting

- Default `page = 0`, `size = 20` (`AppConstants.DEFAULT_PAGE_SIZE`), `sort = createdAt,desc`.
- Standard `page`, `size`, `sort` query params (see [api-common.md](./api-common.md)).

### Delegation and safety rules

The controller checks access to the endpoint. The service checks write authority against
the caller's active account and the highest explicit administrative role present in both
the account and the access token.

| Actor | Create with roles | Existing target for update, lock, unlock or soft delete | Roles allowed after update |
| --- | --- | --- | --- |
| `STAFF` / `CUSTOMER` | Denied | Denied | Denied |
| `ADMIN` | `STAFF` | Other system users whose only system role is `STAFF` | `STAFF` |
| `SUPER_ADMIN` | `STAFF`, `ADMIN`, `SUPER_ADMIN` | Other system users | `STAFF`, `ADMIN`, `SUPER_ADMIN` |

- All roles in a requested set must fit the caller's scope. Replacing the set also
  requires authority over the target's existing system roles.
- Customer mutation endpoints reject targets linked to a system account. Use the staff
  API when a system user also has a customer profile.
- Callers may edit their own profile fields. Changing their own roles or status, or
  soft-deleting their own account, returns `403 FORBIDDEN`.
- The last active `SUPER_ADMIN` cannot be deleted, deactivated, locked or demoted.
  Staff writes acquire a database lock before reading the actor and target, and retain
  it until commit.
- Create, effective role or status changes, and soft delete require a trimmed reason of
  1–500 characters. Profile edits and requests that repeat the current role set and
  status can omit the reason.
- Audit records include the actor and target, the reason when required, and the role set,
  status and soft-delete flag before and after the write. Create has no prior state.
  The account write and its audit record commit together.
- Scope violations return `403 FORBIDDEN`. Missing, blank or oversized required reasons
  return `422 VALIDATION_ERROR`.

### Soft-delete behaviour

- `DELETE` performs a soft delete and sets status to `INACTIVE`.
- Deleted users cannot log in or refresh their session. Each authenticated request checks
  the current account state and assigned roles. Locked or deleted callers receive
  `401 UNAUTHORIZED` on protected routes.

### Error codes

| Code | When |
| --- | --- |
| `USER_NOT_FOUND` | id does not exist, user is soft-deleted, or the user is CUSTOMER-only (treated as not-found here) |
| `EMAIL_ALREADY_EXISTS` | create with duplicate email |
| `PHONE_ALREADY_EXISTS` | create or update with duplicate phone |
| `VALIDATION_ERROR` | Empty or invalid role set, or a required reason is missing, blank or longer than 500 characters |
| `BAD_REQUEST` | unknown role names supplied, `roles` contains `CUSTOMER`, or `filter.role=CUSTOMER` |
| `FORBIDDEN` | safety rule violation (self-delete, last SUPER_ADMIN, etc.) or insufficient privileges |

### GET `/api/v1/admin/users`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: list system users with filter and pagination
- Query params:
  - `AdminUserFilter` fields (see DTOs)
  - `page`, `size`, `sort`
- Response:
  - `ApiResponse<PagedResponse<UserResponse>>`

### GET `/api/v1/admin/users/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: get a single system user by id
- Soft-delete behaviour: a soft-deleted user returns `USER_NOT_FOUND`
- Response:
  - `ApiResponse<UserResponse>`

### POST `/api/v1/admin/users`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create a system user with explicit role assignment
- Request body:
  - `CreateUserRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<UserResponse>`

### PATCH `/api/v1/admin/users/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update — only provided fields are applied
- Request body:
  - `UpdateUserRequest`
- Response:
  - `ApiResponse<UserResponse>`

### DELETE `/api/v1/admin/users/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete and deactivate the user (see soft-delete behaviour above)
- JSON request body: `{"reason":"..."}` (required)
- Response:
  - `ApiResponse<Void>` with `data = null`

---

## 12. Promotion

### DTOs

- `PromotionFilter`
  - `name`
  - `scope`
  - `active`
  - `dateFrom`
  - `dateTo`
  - `isDeleted`, `includeDeleted`
- `PromotionResponse`
  - `id`, `name`, `description`
  - `discountType`, `discountValue`, `maxDiscountAmount`, `minimumOrderAmount`
  - `scope`, `startDate`, `endDate`
  - `active`, `usageLimit`, `usageCount`
  - `rules`
  - `createdAt`, `updatedAt`
- `PromotionRuleResponse`
  - `id`, `ruleType`, `ruleValue`, `description`
- `CreatePromotionRequest`
  - `name`: required, max 200
  - `description`: optional, max 2000
  - `discountType`: required
  - `discountValue`: required, decimal >= 0.01
  - `maxDiscountAmount`: optional, decimal >= 0.01
  - `minimumOrderAmount`: optional, decimal >= 0
  - `scope`: required
  - `startDate`: required
  - `endDate`: required
  - `usageLimit`: optional, min 1
- `UpdatePromotionRequest`
  - partial update version of:
  - `name`, `description`, `discountValue`, `maxDiscountAmount`, `minimumOrderAmount`, `startDate`, `endDate`, `active`, `usageLimit`
- `AddRuleRequest`
  - `ruleType`: required
  - `ruleValue`: required, max 500
  - `description`: optional, max 255

### POST `/api/v1/admin/promotions`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create promotion
- Request body:
  - `CreatePromotionRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<PromotionResponse>`

### GET `/api/v1/admin/promotions/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: get promotion by ID
- Soft-delete behavior:
  - a soft-deleted promotion returns `PROMOTION_NOT_FOUND`
- Response:
  - `ApiResponse<PromotionResponse>`

### GET `/api/v1/admin/promotions`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: list promotions
- Soft-delete behavior:
  - soft-deleted promotions are excluded by default
- Filters:
  - `name`, `scope`, `active`, `dateFrom`, `dateTo`, `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,asc`
- Response:
  - `ApiResponse<PagedResponse<PromotionResponse>>`

### PATCH `/api/v1/admin/promotions/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update promotion
- Request body:
  - `UpdatePromotionRequest`
- Response:
  - `ApiResponse<PromotionResponse>`

### DELETE `/api/v1/admin/promotions/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete promotion
- Current HTTP status:
  - `204 No Content`
- Response:
  - treat as empty body

### POST `/api/v1/admin/promotions/{id}/rules`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: add rule to promotion
- Request body:
  - `AddRuleRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<PromotionResponse>`

### DELETE `/api/v1/admin/promotions/{id}/rules/{ruleId}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: remove rule from promotion
- Current HTTP status:
  - `204 No Content`
- Response:
  - treat as empty body

---

## 13. Voucher

### DTOs

- `VoucherFilter`
  - `code`
  - `promotionId`
  - `active`
  - `dateFrom`
  - `dateTo`
  - `isDeleted`, `includeDeleted`
- `VoucherResponse`
  - `id`, `code`, `promotionId`, `promotionName`
  - `discountType`, `discountValue`, `maxDiscountAmount`, `minimumOrderAmount`
  - `usageLimit`, `usageCount`, `usageLimitPerUser`
  - `startDate`, `endDate`, `active`, `createdAt`
- `VoucherUsageResponse`
  - `id`, `voucherId`, `voucherCode`, `customerId`, `orderId`, `discountAmount`, `usedAt`
- `CreateVoucherRequest`
  - `code`: optional, max 100
  - `promotionId`: required
  - `usageLimit`: optional, min 1
  - `usageLimitPerUser`: optional, min 1
  - `startDate`: required
  - `endDate`: required
- `UpdateVoucherRequest`
  - partial update version of:
  - `usageLimit`, `usageLimitPerUser`, `startDate`, `endDate`, `active`

### GET `/api/v1/admin/vouchers/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get voucher by ID
- Soft-delete behavior:
  - a soft-deleted voucher returns `VOUCHER_NOT_FOUND`
- Response:
  - `ApiResponse<VoucherResponse>`

### GET `/api/v1/admin/vouchers/code/{code}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get voucher by code
- Soft-delete behavior:
  - a soft-deleted voucher returns `VOUCHER_NOT_FOUND`
- Response:
  - `ApiResponse<VoucherResponse>`

### GET `/api/v1/admin/vouchers`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list vouchers
- Soft-delete behavior:
  - soft-deleted vouchers are excluded by default
- Filters:
  - `code`, `promotionId`, `active`, `dateFrom`, `dateTo`, `isDeleted`, `includeDeleted`
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
- Response:
  - `ApiResponse<PagedResponse<VoucherResponse>>`

### GET `/api/v1/admin/vouchers/{id}/usages`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get voucher usage history
- Soft-delete behavior:
  - a soft-deleted voucher returns `VOUCHER_NOT_FOUND`
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
- Response:
  - `ApiResponse<PagedResponse<VoucherUsageResponse>>`

### POST `/api/v1/admin/vouchers`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: create voucher
- Request body:
  - `CreateVoucherRequest`
- Current HTTP status:
  - `200 OK`
- Response:
  - `ApiResponse<VoucherResponse>`

### PATCH `/api/v1/admin/vouchers/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update voucher
- Request body:
  - `UpdateVoucherRequest`
- Response:
  - `ApiResponse<VoucherResponse>`

### DELETE `/api/v1/admin/vouchers/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete voucher
- Response:
  - `ApiResponse<Void>`

---

## 14. Review

This file only documents the current admin-prefixed review API.

The [review image contract](review-media-contract.md) documents the attachment fields and delivery rules under BE #116.
The [private asset contract](private-asset-storage.md) covers moderated review videos and private return PDFs under BE #47.

Excluded from this file:

- `GET /api/v1/reviews/pending`
- `GET /api/v1/reviews/{id}`
- `PATCH /api/v1/reviews/{id}/moderate`
- `DELETE /api/v1/reviews/{id}`

Those legacy moderation endpoints exist in code but are not under `/api/v1/admin/**`.

### DTOs

- `ReviewFilter`
  - `status`
  - `productId`
  - `customerId`
  - `minRating`
  - `maxRating`
  - `isDeleted`, `includeDeleted`
- `ReviewResponse`
  - `id`
  - `customerId`, `customerName`
  - `productId`, `productName`
  - `variantId`, `variantName`, `sku`
  - `orderItemId`
  - `rating`, `comment`
  - `status`, `adminNote`, `moderatedAt`, `moderatedBy`
  - `createdAt`, `updatedAt`
- `UpdateReviewStatusRequest`
  - `status`: required
  - `adminNote`: optional, max 500

### GET `/api/v1/admin/reviews`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list reviews across all statuses
- Soft-delete behavior:
  - soft-deleted reviews are excluded by default
- Filters:
  - `status`, `productId`, `customerId`, `minRating`, `maxRating`, `isDeleted`, `includeDeleted`
- Pagination and sorting:
  - `page`
  - `size`
  - `sort`
  - `direction`
  - defaults: `page=0`, `size=20`, `sort=createdAt`, `direction=desc`
- Response:
  - `ApiResponse<PagedResponse<ReviewResponse>>`

### GET `/api/v1/admin/reviews/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get review by ID
- Soft-delete behavior:
  - a soft-deleted review returns `REVIEW_NOT_FOUND`
- Response:
  - `ApiResponse<ReviewResponse>`

### PATCH `/api/v1/admin/reviews/{id}/status`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: approve or reject a pending review
- Conflict: concurrent moderation can commit only one decision. A later attempt
  returns `409 REVIEW_ALREADY_MODERATED` and can reload the saved result.
- Request body:
  - `UpdateReviewStatusRequest`
- Response:
  - `ApiResponse<ReviewResponse>`

---

## 15. Notification

### DTOs

- `BroadcastNotificationRequest`
  - `type`: required
  - `title`: required, max 255
  - `message`: required, max 5000
  - `referenceType`: optional, max 50
  - `referenceId`: optional, max 100
  - `customerIds`: optional list of UUID; empty/null means all customers

### POST `/api/v1/admin/notifications/broadcast`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: broadcast notification to selected or all customers
- Request body:
  - `BroadcastNotificationRequest`
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<Map<String, Integer>>`
  - response data shape:
    - `sent`
- Note:
  - `referenceId` is parsed as a UUID string by the service
  - invalid UUID text is accepted by the request DTO but stored as `null`

---

## 16. Audit

### DTOs

- `AuditLogFilter`
  - `entityType`
  - `entityId`
  - `action`
  - `actor`
  - `fromDate`
  - `toDate`
- `AuditLogResponse`
  - `id`, `action`
  - `entityType`, `entityId`
  - `actor`, `ipAddress`, `requestId`
  - `details`
  - `createdAt`

### GET `/api/v1/admin/audit-logs`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: list audit log entries
- Filters:
  - `entityType`, `entityId`, `action`, `actor`, `fromDate`, `toDate`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,desc`
- Response:
  - `ApiResponse<PagedResponse<AuditLogResponse>>`

### GET `/api/v1/admin/audit-logs/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: get one audit log entry
- Response:
  - `ApiResponse<AuditLogResponse>`

---

## 17. Customer

Manages **customer profiles only**. The list, detail, update, status and delete
endpoints all query `Customer` joined with the linked `User` — they never
operate on the `users` table directly. System users (STAFF/ADMIN/SUPER_ADMIN)
are managed under `/api/v1/admin/users` (see section 11).

Customer APIs cannot assign STAFF / ADMIN / SUPER_ADMIN roles — role assignment
is intentionally outside the surface of this module.

### DTOs

- `AdminCustomerFilter`
  - `keyword`: free-text, matched against `email`, `firstName`, `lastName`, `phoneNumber` of the linked user
  - `email`: partial, case-insensitive on linked user's email
  - `phoneNumber`: partial match on linked user's phone
  - `status`: `UserStatus` (`ACTIVE`, `INACTIVE`, `LOCKED`) — applied to the linked user
  - `gender`: `Gender` (`MALE`, `FEMALE`, `OTHER`)
  - `minLoyaltyPoints`: optional, inclusive lower bound on available points
  - `maxLoyaltyPoints`: optional, inclusive upper bound on available points
  - `dateFrom`: optional ISO date — inclusive lower bound on `Customer.createdAt`
  - `dateTo`: optional ISO date — inclusive upper bound on `Customer.createdAt`
  - `isDeleted`: optional — `false` = active only (default), `true` = deleted only
  - `includeDeleted`: optional — `true` returns both active and deleted rows
- `AdminCustomerResponse`
  - `id` (customerId), `userId`, `email`
  - `firstName`, `lastName`, `phoneNumber`
  - `status` (from linked user), `gender`, `birthDate`, `avatarUrl`, `avatarStorageKey`, `loyaltyPoints`
  - `membership`: `availablePoints`, `qualifyingPoints`, `tier`, `nextTier`, `pointsToNextTier`, `progressPercent`. `loyaltyPoints` is the available balance. `DIAMOND` has `nextTier: null`, `pointsToNextTier: 0`, and `progressPercent: 100`.
  - `createdAt`, `updatedAt` (from `Customer`)
  - never exposes the user's `passwordHash`
- `UpdateCustomerRequest` — all fields optional, partial update
  - `firstName`, `lastName`: max 100; applied to `User`
  - `phoneNumber`: `@PhoneNumber`; applied to `User`; uniqueness enforced
  - `gender`, `birthDate`: applied to `Customer`
  - `avatarUrl`: max 500; applied to `Customer`; blank string clears the avatar
  - `avatarStorageKey`: optional verified `CUSTOMER_AVATAR` asset; mutually exclusive with a non-blank `avatarUrl`
  - **Not updatable** here: `email`, `password`, `status`, `roles`. Use `/status` for status, `admin/users` for system roles.
- `UpdateCustomerStatusRequest`
  - `status`: required `UserStatus` — propagated to the linked `User.status`

### Access

- `GET` endpoints: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- `PATCH` and `DELETE`: `ADMIN`, `SUPER_ADMIN`
- All endpoints require `Authorization: Bearer <accessToken>`

The membership routes use Loyalty permissions. `GET /api/v1/admin/customers/{customerId}/membership/ledger` allows ADMIN, SUPER_ADMIN, and STAFF assigned to Loyalty support. ADMIN and SUPER_ADMIN can propose adjustments. A different SUPER_ADMIN must approve before balances change. See [Customer membership](customer-membership.md#membership-api) for history filters, document references, and the adjustment contract.

### Pagination & sorting

- Default `page = 0`, `size = 20` (`AppConstants.DEFAULT_PAGE_SIZE`), `sort = createdAt,desc` on `Customer.createdAt`.
- Standard `page`, `size`, `sort` query params (see [api-common.md](./api-common.md)).

### Soft-delete behaviour

- `DELETE` is a soft delete only — there is no hard-delete path.
- Both `Customer` and the linked `User` rows are marked deleted, and the user's
  status is forced to `INACTIVE` so the account cannot authenticate.
- Deleted customers are filtered out by Hibernate `@SQLRestriction`. Pass
  `includeDeleted=true` (or `isDeleted=true`) on the list endpoint to surface
  them.
- Historical orders, reviews, payments, invoices, shipments and audit log rows
  remain intact at the database level — they continue to reference the
  customer/user PKs.

### Error codes

| Code | When |
| --- | --- |
| `CUSTOMER_NOT_FOUND` | id does not exist or customer is soft-deleted |
| `USER_NOT_FOUND` | linked user is missing (defensive — should not happen) |
| `PHONE_ALREADY_EXISTS` | update with a phone number that belongs to another active user |
| `VALIDATION_ERROR` | DTO field violation (`@Size`, `@PhoneNumber`, `@NotNull` on status) |
| `BAD_REQUEST` | malformed payload |
| `FORBIDDEN` | insufficient privileges |

### GET `/api/v1/admin/customers`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: list customer profiles with filter and pagination
- Soft-delete behavior:
  - soft-deleted customers are excluded by default
- Filters:
  - `AdminCustomerFilter` fields (see DTOs)
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,desc`
- Response:
  - `ApiResponse<PagedResponse<AdminCustomerResponse>>`

### GET `/api/v1/admin/customers/{id}`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`
- Description: get a single customer profile by id
- Soft-delete behaviour: a soft-deleted customer returns `CUSTOMER_NOT_FOUND`
- Response:
  - `ApiResponse<AdminCustomerResponse>`

### GET `/api/v1/admin/customers/{customerId}/addresses`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`. The response carries `Cache-Control: no-store`.
- `customerId` is the Customer profile ID. Missing and soft-deleted profiles return `404 CUSTOMER_NOT_FOUND`.
- Response: `ApiResponse<List<AddressResponse>>`. Entries are current saved addresses, default first and then newest. Deleted addresses are omitted. A profile with no saved addresses returns `data: []`.
- The [AddressResponse fields](customer-api-contract.md#4-addresses) match the customer address book. For the address captured at checkout, use `receiverName`, `receiverPhone` and the `shipping*` fields in `GET /api/v1/admin/orders/{id}`. Editing or deleting a saved address leaves those order fields intact.

### GET `/api/v1/admin/customers/{customerId}/summary`

- Access: `STAFF`, `ADMIN`, `SUPER_ADMIN`. The response carries `Cache-Control: no-store`.
- `customerId` is the Customer profile ID. Missing and soft-deleted profiles return `404 CUSTOMER_NOT_FOUND`.
- Response: `ApiResponse<CustomerPurchaseSummary>` with the fields below. This endpoint always reads across the customer's lifetime, regardless of admin order filters or pagination.

| Field | Meaning |
| --- | --- |
| `customerId`, `period` | Profile ID and lifetime reporting window. `period.type` is `LIFETIME`. `period.asOf` is an ISO date-time with offset. `period.timeZone` identifies the backend timezone used to interpret stored timestamps. |
| `ordersCreated` | Original orders, including unpaid and cancelled orders. The current exchange workflow creates zero-price replacements. Those replacements are excluded. |
| `successfulPurchases`, `lastPurchaseAt` | Completed original orders with confirmed full collection and positive value after settled refunds. The latest eligible order's creation time is returned as an ISO date-time with offset. If there are no eligible orders, the field is null. |
| `netCollected` | Confirmed collections less settled refunds. Includes shipping, surcharges and VAT when included in the amount collected or refunded. Cancelled orders contribute cash still held and are also flagged for reconciliation. |
| `currency` | `VND` for all monetary fields. PayPal collections contribute their validated VND accounting amount using the stored conversion. Provider-currency amounts never enter the sum. Transactions without verifiable accounting or collection evidence are flagged. |
| `reconciliation.status` | `PENDING` when any of the items below require reconciliation. Otherwise, `CLEAR`. |
| `reconciliation.ordersAwaitingCodCollection`, `codAwaitingCollectionAmount` | Count and order amount for delivered or completed COD orders awaiting successful `COD_COLLECTION` evidence. |
| `reconciliation.pendingRefundAmount` | Requested or processing refunds on confirmed payments. These amounts reduce net collected only after settlement. |
| `reconciliation.cancelledUnrefundedAmount` | Confirmed cash still held on cancelled orders after settled refunds. It is already included in `netCollected` and can overlap `pendingRefundAmount`. |
| `reconciliation.unverifiedOrderCount` | Orders with missing or inconsistent payment or refund evidence, such as historical COD marked paid without collection evidence or PayPal without a verifiable conversion. This count can overlap the COD count. |

Totals are zero for a profile without orders. The read groups refunds by payment and uses collection evidence by existence, so multiple audit events and equal-valued refunds do not duplicate a payment. A payment with a completed refund missing its settlement timestamp or with refunds above its collected amount is flagged and held out of net collected. Loyalty #85 uses a separate merchandise-only basis for points.

### GET `/api/v1/admin/customers/analytics/*`

The read-only Customer care API provides `segments`, `repeat-purchases`, and `offer-usage`. It requires effective `customer.read` permission and returns `Cache-Control: no-store`. See the [analytics contract and fixture](customer-care-analytics.md) and [OpenAPI](customer-care-openapi.yaml). Promotion-owned issuance and availability operations are described in the [first-party evidence contract](customer-care-analytics.md#first-party-evidence).

### PATCH `/api/v1/admin/customers/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: partial update of customer profile fields. Updates `User` for
  `firstName` / `lastName` / `phoneNumber`, and `Customer` for `gender` /
  `birthDate` / `avatarUrl`. Roles cannot be changed here.
- Request body:
  - `UpdateCustomerRequest`
- Response:
  - `ApiResponse<AdminCustomerResponse>`

### PATCH `/api/v1/admin/customers/{id}/status`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: change the customer's account status. The status is applied to
  the linked `User.status`; `INACTIVE` and `LOCKED` immediately prevent login.
- Request body:
  - `UpdateCustomerStatusRequest`
- Response:
  - `ApiResponse<AdminCustomerResponse>`

### DELETE `/api/v1/admin/customers/{id}`

- Access: `ADMIN`, `SUPER_ADMIN`
- Description: soft-delete the customer profile and the linked user account
  (see soft-delete behaviour above)
- Response:
  - `ApiResponse<Void>` with `data = null`



### Shipment milestone reconciliation (Issue #67)

See [carrier lifecycle and exception contract](carrier-integration-flow.md#shipment-milestone-reconciliation-issue-67).
Shipment responses add nullable `attention` (DELIVERY_FAILED, CARRIER_CANCELLED,
RETURNED_HANDLING), available to Admin and the owning Customer. Booking does not
mark the order SHIPPED; pickup does. COD collection remains a separate action.

## Catalog size guides and product badges

Requires `ADMIN` or `SUPER_ADMIN`. Requests and responses use the existing API envelope. List endpoints use `page` and `size`.

| Method and route under `/api/v1/admin` | Behavior |
| --- | --- |
| `GET /size-guides` | Paged summaries with optional `search` by name |
| `GET /size-guides/{id}` | Guide name, state, version and full content |
| `POST /size-guides`, `PUT /size-guides/{id}` | Create or update a guide. PUT requires current `version` |
| `POST /size-guides/{id}/copy` | Copy content as an inactive guide without assignments |
| `GET /size-guides/{id}/assignments` | Assigned scopes for this guide with IDs and available target names |
| `PUT /size-guides/{id}/assignments` | Assign an active guide or atomically replace the guide in an existing scope |
| `DELETE /size-guides/{id}/assignments/{key}` | Remove the assignment if it still belongs to this guide |
| `GET /product-badges`, `GET /product-badges/{id}` | Paged list or single definition |
| `POST /product-badges`, `PUT /product-badges/{id}` | Save code, label, active state and priority. PUT requires current `version` |
| `GET /product-badges/{id}/products` | Paged assigned products |
| `PUT /product-badges/{id}/products/{productId}`, `DELETE /product-badges/{id}/products/{productId}` | Idempotent assignment and removal |

Size guide payload is `{ name, active, version?, content }`. Content has ordered `columns` and `rows`, `measurement: BODY | GARMENT`, optional `measurementImageUrl` (public HTTPS), and optional `notes`. Column shape is `{ key, label, unit }` with `CM | IN | KG`. Row shape is `{ size, values: { [columnKey]: { min, max? } } }`. Each size has one value per column. Limits are 12 columns and 40 rows. Reversed ranges, duplicate column keys and duplicate size labels fail validation.

Assignment payload is `{ scope, productId?, categoryId?, brandId?, priority }` with `PRODUCT`, `CATEGORY_BRAND`, `BRAND`, `CATEGORY` and `SHOP`. Supply the target IDs for the selected scope. A lower priority wins within a scope when a product has more than one matching category. Reassigning a scope replaces its previous guide. Disabling a guide retains assignments for reactivation and the storefront falls back to the next eligible scope.

A badge uses `{ code, label, active, priority, version? }`. Codes must be unique and use uppercase letters, numbers or underscores. Existing commerce-state codes are reserved. The storefront excludes inactive badges and sorts by priority ascending, then code. Creation and assignment are manual. No default badge is automatically linked to a product.


## VAT configuration and order tax estimates (#87)

See [VAT configuration and snapshot contract](checkout-order-operations.md#vat-configuration-and-snapshots) for tax category, revision, assignment, permissions and order estimate routes.

## Loyalty Redemption

Xem [hợp đồng đổi quà và lịch sử điểm](loyalty-redemption-api.md) và [OpenAPI](loyalty-redemption-openapi.yaml).
