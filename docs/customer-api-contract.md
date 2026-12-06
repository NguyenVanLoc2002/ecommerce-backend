# Customer API Contract

This document covers the current public and customer-facing API surface outside `/api/v1/admin/**`.

Source of truth:
- public/customer controllers under `src/main/java/com/locnguyen/ecommerce/domains/*/controller`
- related DTOs, services, and shared response types

Explicitly excluded:
- all `/api/v1/admin/**` routes
- legacy admin-only moderation routes under `/api/v1/reviews/**`

Shared response, error, auth, enum, and pagination rules are defined in [api-common.md](./api-common.md).

---

## 1. Route scope and auth notes

### Included route families

- auth
- profile
- addresses
- product/category/brand browsing
- cart
- orders
- payments
- voucher validation
- shipments
- invoices
- reviews
- notifications

### Important current-code note

Customer clients never call gateway webhooks. Gateways use `POST /api/v1/webhooks/payment/{provider}` (or the PayPal-specific route), where the registered provider verifies its signature before payment state changes.

### Legacy review moderation routes intentionally excluded

These non-admin paths exist in code but are admin/staff endpoints, not customer APIs:

- `GET /api/v1/reviews/pending`
- `GET /api/v1/reviews/{id}`
- `PATCH /api/v1/reviews/{id}/moderate`
- `DELETE /api/v1/reviews/{id}`

---

## 2. Auth

### DTOs

- `RegisterRequest`
  - `email`: required, valid email, max 255
  - `password`: required, 8-64 chars, at least one lowercase letter, one uppercase letter, and one digit
  - `firstName`: required, max 100
  - `lastName`: optional, max 100
  - `phoneNumber`: optional, `@PhoneNumber`
- `LoginRequest`
  - `email`: required, valid email
  - `password`: required
- `RefreshTokenRequest`
  - `refreshToken`: optional, deprecated fallback for refresh only
- `AuthResponse`
  - `user`
  - `tokens`
- `UserResponse`
  - `id`, `email`, `firstName`, `lastName`, `phoneNumber`
  - `status`, `roles`, `createdAt`
- `TokenResponse`
  - `accessToken`, `tokenType`, `expiresIn`

### Current auth contract

- Register and login both return `ApiResponse<AuthResponse>`.
- `AuthResponse.data.tokens` contains `accessToken`, `tokenType`, and `expiresIn`.
- Register and login set the refresh token in an HttpOnly cookie.
- Refresh reads the cookie by default and returns only a new access token in the JSON body.
- A JSON-body `refreshToken` fallback is still accepted temporarily for refresh and is deprecated.
- Logout revokes the current refresh session, clears the cookie, and blacklists the presented access token when valid.
- There is no password-change or password-reset endpoint in the current backend source.
- The same login endpoint is used for customer and non-customer accounts; authorization is role-based after login.

### Frontend contract notes

- Frontends must call login, refresh, and logout with `withCredentials: true`.
- Frontends must not store refresh tokens in LocalStorage, sessionStorage, or other JavaScript-accessible storage.
- Frontends may keep a temporary body-based refresh fallback only during migration and should remove it once all environments rely on the cookie flow.

### POST `/api/v1/auth/register`

- Access: public
- Description: create customer account and return auth payload
- Request body:
  - `RegisterRequest`
- `confirmationToken`: send the opaque token from the latest successful Preview for this cart and checkout selection. Create recalculates the financial terms before committing any order, payment, reservation, voucher usage or audit.
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<AuthResponse>`

### POST `/api/v1/auth/login`

- Access: public
- Description: login by email/password
- Request body:
  - `LoginRequest`
- Response:
  - `ApiResponse<AuthResponse>`
- Current response behavior:
  - returns `data.user`
  - returns `data.tokens.accessToken`
  - returns `data.tokens.tokenType`
  - returns `data.tokens.expiresIn`
- Cookie behavior:
  - sets the refresh-token cookie
  - cookie defaults: `HttpOnly`, `SameSite=Lax`, `Path=/api/v1/auth`
  - `Secure` is configurable and should be `true` in production

### POST `/api/v1/auth/refresh-token`

- Access: public
- Description: exchange refresh token for a new access token and rotated refresh cookie
- Request body:
  - `RefreshTokenRequest`
- Response:
  - `ApiResponse<TokenResponse>`
- Transport behavior:
  - reads refresh token from HttpOnly cookie by default
  - temporarily supports `refreshToken` from request JSON body as a deprecated fallback
  - does not read from `Authorization`
- Rotation behavior:
  - rotates the refresh token cookie on every success
  - returns only `accessToken`, `tokenType`, and `expiresIn`
  - revokes the previously issued refresh session
  - rejects reused/mismatched refresh tokens with `401`

### POST `/api/v1/auth/logout`

- Access: public/idempotent
- Description: revoke current refresh session, clear refresh cookie, and blacklist current access token when supplied
- Response:
  - `ApiResponse<Void>`
- Current behavior:
  - accepts missing or expired access token without failing
  - blacklists the presented access token in Redis until access-token expiry when valid
  - revokes the matching refresh session when the refresh cookie is present
  - clears the refresh-token cookie

### Current auth storage model

- Refresh sessions are stored in Redis with TTL.
- Redis stores a SHA-256 hash of the refresh token, not the raw token.
- Refresh tokens carry session identity (`jti`) plus principal and family claims for server-side validation and revocation.
- `AuthService.revokeAllRefreshSessions(principalType, principalId)` is available for a future password-change integration.

### GET `/api/v1/auth/sessions`

- Access: CUSTOMER Bearer token. The optional HttpOnly refresh cookie identifies the current session. Browser clients use credentials to send this cookie.
- Response: `ApiResponse<List<CustomerSessionResponse>>`. Each record has `id` (stable across rotation), `userAgent` (nullable display text), `lastRefreshedAt` (initial login or last refresh), `expiresAt` and `current`.
- The response lists active refresh sessions for the authenticated customer. Without a matching active cookie, every entry has `current: false`. The current session sorts first, then the remaining sessions sort by most recent refresh.
- The endpoint does not return IP addresses, geolocation, tokens or token hashes. Its response uses `Cache-Control: no-store`.

### DELETE `/api/v1/auth/sessions/{sessionId}` and DELETE `/api/v1/auth/sessions`

- Access: CUSTOMER Bearer token and a matching active HttpOnly refresh cookie. Send credentials. The single operation revokes the selected other session. The collection operation revokes all other sessions.
- Response: `ApiResponse<Void>`. Missing, expired or mismatched current cookie or a request targeting the current session returns `400 BAD_REQUEST`. Use the existing logout endpoint for the current session. An unknown session ID is a no-op and does not disclose ownership.
- After success, the targeted families' access and refresh tokens are rejected, including after concurrent refresh rotation. Requests that already passed authentication can finish.
- During rollout, legacy access JWTs have no session identifier. The first device revocation blocks legacy access JWTs for that customer. The current and retained sessions can keep their refresh cookies and obtain new access JWTs by refreshing.

### POST `/api/v1/auth/password/forgot`

- Access: public, no token required.
- Description: request a password-reset OTP. Always returns 200 to avoid leaking which emails are registered.
- Request body: `ForgotPasswordRequest { email }`.
- Response: `ApiResponse<Void>` (`code: SUCCESS`).
- Side effects (when the email belongs to an active account):
  - issues a 6-digit OTP, stored as a SHA-256 hash with a server pepper
  - dispatches the OTP via `EmailSender`
  - increments the per-target rate-limit counters (Redis)
- Errors: `OTP_RATE_LIMITED` (429) when the cooldown / window limit is exceeded.

### POST `/api/v1/auth/password/forgot/verify`

- Access: public.
- Description: verify the OTP and obtain a one-shot reset token.
- Request body: `VerifyOtpRequest { email, otp }`.
- Response: `ApiResponse<ResetTokenResponse { resetToken, expiresAt }>`.
- Errors: `OTP_INVALID`, `OTP_EXPIRED`, `OTP_USED`, `OTP_TOO_MANY_ATTEMPTS`.

### POST `/api/v1/auth/password/reset`

- Access: public.
- Description: consume the reset token, update the password, revoke all refresh sessions.
- Request body: `ResetPasswordRequest { resetToken, newPassword, confirmPassword }`.
- Password policy: min 8 chars, requires uppercase, lowercase, digit; cannot equal the current password.
- Response: `ApiResponse<Void>`.
- Errors: `RESET_TOKEN_INVALID`, `RESET_TOKEN_EXPIRED`, `PASSWORD_MISMATCH`, `PASSWORD_POLICY_VIOLATED`, `PASSWORD_REUSED`, `USER_NOT_FOUND`, `ACCOUNT_DISABLED`.

### POST `/api/v1/account/email-verification`

- Access: CUSTOMER Bearer token.
- Sends a six-digit code to the authenticated account's existing email using the dedicated email-verification purpose. No request body is required.
- Response: `ApiResponse<Void>`. Already-verified accounts return success without sending another code. OTP send rate limits apply.

### POST `/api/v1/account/email-verification/confirm`

- Access: CUSTOMER Bearer token.
- Request: `{ "otp": "123456" }`.
- On success, consumes the code and records verification for the current email. Response is `ApiResponse<Void>`. Read `GET /api/v1/me` to refresh the badge.
- Invalid, expired, exhausted or mismatched codes follow the existing OTP error contract. Password-reset codes do not verify email.

### POST `/api/v1/account/password/change`

- Access: authenticated (Bearer JWT).
- Description: authenticated change-password. Verifies the current password, applies the policy, and revokes all refresh sessions on success.
- Request body: `ChangePasswordRequest { currentPassword, newPassword, confirmPassword }`.
- Response: `ApiResponse<Void>`.
- Errors: `CURRENT_PASSWORD_INVALID`, `PASSWORD_MISMATCH`, `PASSWORD_POLICY_VIOLATED`, `PASSWORD_REUSED`.

### TODO / Future work

- Promote `app.security.refresh-token-body-fallback-enabled` to `false` in all environments and fully remove the body fallback in a later release.
- Enable `app.security.csrf-double-submit-enabled=true` once the front end echoes `X-XSRF-TOKEN`.
- Replace `LoggingEmailSender` with a real SMTP / SES provider before production rollout.

---

## 3. User profile

### DTOs

- `UserProfileResponse`
  - `id`, `email`, `firstName`, `lastName`, `phoneNumber`
  - `status`, `roles`
  - `emailVerified` (boolean, false until the dedicated OTP flow succeeds)
  - `customerId`, `gender`, `birthDate`, `avatarUrl`, `loyaltyPoints`, `membership`
  - `createdAt`
- `UpdateProfileRequest`
  - `firstName`: optional, max 100
  - `lastName`: optional, max 100
  - `phoneNumber`: optional, `@PhoneNumber`
  - `gender`: optional
  - `birthDate`: optional

### GET `/api/v1/me`

- Access: authenticated
- Description: get current user profile
- Response:
  - `ApiResponse<UserProfileResponse>`

For a customer profile, `membership` provides `availablePoints`, `qualifyingPoints`, `tier`, `nextTier`, `pointsToNextTier`, and `progressPercent`. `loyaltyPoints` remains the available balance for existing clients. `DIAMOND` returns `nextTier: null`, `pointsToNextTier: 0`, and `progressPercent: 100`. Profiles on older Backend versions may omit `membership`.

### GET `/api/v1/loyalty/ledger`

- Access is limited to the authenticated customer's own history.
- The response wraps `PagedResponse<LedgerEntry>`. Filters, ordering, and nullable fields are defined in [Customer membership](customer-membership.md#membership-api).

### PATCH `/api/v1/me`

- Access: authenticated
- Description: partial update current profile
- Request body:
  - `UpdateProfileRequest`
- Response:
  - `ApiResponse<UserProfileResponse>`

---

## 4. Addresses

### DTOs

- `AddressResponse`
  - `id`, `receiverName`, `phoneNumber`
  - `streetAddress`, `ward`, `district`, `city`, `postalCode`
  - `addressType`, `isDefault`, `label`, `fullAddress`
  - `createdAt`
  - `isDefault` is the persisted default flag. The response also includes the legacy `default` key with the same value. Send `isDefault` in requests.
- `CreateAddressRequest`
  - `receiverName`: required, max 100
  - `phoneNumber`: required, `@PhoneNumber`
  - `streetAddress`: required, max 255
  - `provinceCode`: required, 2 digits as a string
  - `wardCode`: required, 5 digits as a string, active within the province
  - `postalCode`: optional, max 20
  - `addressType`: required
  - `isDefault`: optional
  - `label`: optional, max 50
- `UpdateAddressRequest`
  - partial update version of:
  - `receiverName`, `phoneNumber`, `streetAddress`, `provinceCode`, `wardCode`, `postalCode`, `addressType`, `isDefault`, `label`
  - To change location, send both codes. For other edits, omit both codes. Backend resolves the names.

### GET `/api/v1/addresses`

- Access: authenticated customer flow
- Description: list my addresses
- Response:
  - `ApiResponse<List<AddressResponse>>`
- Ordering note:
  - default address first, then newest first

### GET `/api/v1/addresses/{id}`

- Access: authenticated customer flow
- Description: get one owned address
- Response:
  - `ApiResponse<AddressResponse>`

### POST `/api/v1/addresses`

- Access: authenticated customer flow
- Description: create address
- Request body:
  - `CreateAddressRequest`
- `confirmationToken`: send the opaque token from the latest successful Preview for this cart and checkout selection. Create recalculates the financial terms before committing any order, payment, reservation, voucher usage or audit.
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<AddressResponse>`

### PATCH `/api/v1/addresses/{id}`

- Access: authenticated customer flow
- Description: partial update address
- Request body:
  - `UpdateAddressRequest`
- Response:
  - `ApiResponse<AddressResponse>`

### DELETE `/api/v1/addresses/{id}`

- Access: authenticated customer flow
- Description: soft-delete address
- Response:
  - `ApiResponse<Void>`

---

## 5. Product browsing

### Category DTO

- `CategoryResponse`
  - `id`, `parentId`, `name`, `slug`, `description`, `imageUrl`
  - `status`, `sortOrder`, `createdAt`

### Brand DTO

- `BrandResponse`
  - `id`, `name`, `slug`, `logoUrl`, `description`
  - `sortOrder`, `status`, `createdAt`

### Product DTOs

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
  - `status`, `featured`
  - `brand`, `categories`, `variants`, `media`
  - `createdAt`, `updatedAt`
- `VariantResponse`
  - `id`, `sku`, `barcode`, `variantName`
  - `basePrice`, `salePrice`, `compareAtPrice`
  - `weightGram`, `status`
  - `attributes`
- `AttributeResponse`
  - `name`, `value`
- `MediaResponse`
  - `id`, `mediaUrl`, `mediaType`, `sortOrder`, `primary`, `variantId`

### GET `/api/v1/categories`

- Access: public
- Description: list active categories
- Response:
  - `ApiResponse<List<CategoryResponse>>`

### GET `/api/v1/categories/{id}`

- Access: public
- Description: get category by ID
- Response:
  - `ApiResponse<CategoryResponse>`

### GET `/api/v1/brands`

- Access: public
- Description: list active brands
- Response:
  - `ApiResponse<List<BrandResponse>>`

### GET `/api/v1/brands/{id}`

- Access: public
- Description: get brand by ID
- Response:
  - `ApiResponse<BrandResponse>`

### GET `/api/v1/products`

- Access: public
- Description: list published products
- Filters:
  - `keyword`, `categoryId`, `brandId`, `minPrice`, `maxPrice`, `featured`
  - `status` exists on the DTO but the service forces `PUBLISHED`
- Pagination:
  - `page`, `size`, `sort`
  - default: `size=20`, `sort=createdAt,desc`
- Keyword search:
  - When `keyword` is blank the service uses the standard JPA Specification path.
  - When `keyword` has text the service runs a MariaDB FULLTEXT query against
    `MATCH(products.name, products.slug, products.search_text)` in BOOLEAN MODE.
  - Search is **case-insensitive** and **accent-insensitive** (`Áo` matches `ao`,
    `đầm` matches `dam`) — input is normalised through `SearchTextNormalizer`.
  - Results with a keyword are ordered by FULLTEXT relevance first, then by the
    requested `sort` (whitelisted columns: `createdAt`, `updatedAt`, `name`,
    `status`, `featured`).
  - `minPrice` / `maxPrice` must match the **same** variant; soft-deleted
    variants are ignored.
  - Soft-deleted products are always excluded from this public endpoint.
  - Internal column `products.search_text` is **never** returned in the response.
- Response:
  - `ApiResponse<PagedResponse<ProductListItemResponse>>`

### GET `/api/v1/products/{id}`

- Access: public
- Description: get published product detail
- Response:
  - `ApiResponse<ProductDetailResponse>` with the same effective `returnPolicy` as the slug lookup.

### GET `/api/v1/products/slug/{slug}`

- Access: public
- Description: resolve one published product by its canonical storefront slug.
- Response:
  - `ApiResponse<ProductDetailResponse>` includes `returnPolicy` for discretionary returns. It is the strictest configured policy across the product and its non-deleted categories. If no policy is configured, the value is `REVIEW_REQUIRED`.
  - Values are `STANDARD`, `SEALED_ONLY`, `REVIEW_REQUIRED`, and `CUSTOMIZED_FINAL_SALE`. The checkout flow evaluates the current catalog policy and the order retains the snapshot captured at purchase. Product faults and fulfillment errors follow the order return flow.
  - Clients can omit the policy preview when reading an older response without this field.
- Errors:
  - `PRODUCT_NOT_FOUND` when no active product has the slug
  - `PRODUCT_INACTIVE` when the matching product is not published

---

## 6. Cart

### DTOs

- `AddCartItemRequest`
  - `variantId`: required
  - `quantity`: required, min 1
- `UpdateCartItemRequest`
  - `quantity`: required, min 1
- `CartResponse`
  - `id`, `items`, `totalItems`, `subTotal`, `updatedAt`
- `CartItemResponse`
  - `id`, `variantId`, `variantName`, `sku`
  - `productId`, `productSlug`, `productName`, `brandName`, `productImageUrl`
  - `unitPrice`, `salePrice`
  - `quantity`, `availableStock`, `lineTotal`
  - `createdAt`

### GET `/api/v1/cart`

- Access: authenticated customer flow
- Description: get or lazily create my active cart
- Response:
  - `ApiResponse<CartResponse>`

### POST `/api/v1/cart/items`

- Access: authenticated customer flow
- Description: add item to cart
- Request body:
  - `AddCartItemRequest`
- Response:
  - `ApiResponse<CartResponse>`

### PATCH `/api/v1/cart/items/{itemId}`

- Access: authenticated customer flow
- Description: update cart item quantity
- Request body:
  - `UpdateCartItemRequest`
- Response:
  - `ApiResponse<CartResponse>`

### DELETE `/api/v1/cart/items/{itemId}`

- Access: authenticated customer flow
- Description: remove one cart item
- Response:
  - `ApiResponse<CartResponse>`

### DELETE `/api/v1/cart`

- Access: authenticated customer flow
- Description: clear active cart
- Response:
  - `ApiResponse<Void>`

---

## 7. Order flow

> **Order/customer identity:** The order-time customer snapshot and legacy-order fallback are documented in [Order Management Contract and Safe Migration Proposal](order-management-contracts-proposal.md). `OrderResponse.shippingFee` remains the amount used in the customer order total; any future field for actual or estimated carrier cost is a separate concept and requires an approved compatible API change.

### Order DTOs

- `CheckoutCarrierOptionResponse`
  - `id`, `code`, `name`, `providerType`
  - `logoUrl`, `description`
- `CreateOrderRequest`
  - `shippingAddressId`: required
  - `carrierId`: optional selected carrier ID for server-side shipping quote and shipment preference
  - `paymentMethod`: optional
  - `customerNote`: optional, max 500
  - `voucherCode`: optional
- `OrderFilter`
  - `status`
- `OrderListItemResponse`
  - `id`, `orderCode`, `status`, `paymentMethod`, `paymentStatus`
  - `totalItems`, `totalAmount`, `createdAt`
- `OrderResponse`
  - `id`, `orderCode`, `customerId`
  - `customerNameSnapshot`, `customerEmailSnapshot`, `customerSnapshotAvailable` (identity snapshot for the authenticated order owner; legacy orders may have null values)
  - `status`, `paymentMethod`, `paymentStatus`
  - `paymentStatus` may be `PARTIALLY_REFUNDED` after a confirmed partial refund
  - `receiverName`, `receiverPhone`
  - `shippingStreet`, `shippingWard`, `shippingDistrict`, `shippingCity`, `shippingPostalCode`
  - `carrierId`, `carrierCode`, `carrierName`, `carrierProviderType`
  - `subTotal`, `discountAmount`, `shippingFee`, `totalAmount`
  - `voucherCode`, `customerNote`
  - `items`
  - `createdAt`
- `OrderPreviewResponse`
  - `carrierId`, `carrierCode`, `carrierName`, `carrierProviderType`
  - `shippingServiceName`
  - optional `deliveryEstimate` (configured working-day range from carrier handover)
  - `paymentMethod`
  - `subTotal`, `discountAmount`, `shippingFee`, `totalAmount`
  - `voucherCode`, `customerNote`
- `OrderItemResponse`
  - `id`, `variantId`, `productId`, `productSlug`, `productName`, `brandName`, `variantName`, `sku`, `productImageUrl`
  - `unitPrice`, `salePrice`, `quantity`, `lineTotal`

### GET `/api/v1/carriers/checkout-options`

- Access: authenticated customer flow
- Description: list active carriers currently available for customer checkout
- Response:
  - `ApiResponse<List<CheckoutCarrierOptionResponse>>`
- Current service behavior:
  - returns only carriers with `status = ACTIVE`
  - excludes provider types that do not have a registered provider bean
  - for real providers such as `AHAMOVE`, excludes carriers whose config is missing or disabled
  - response does not include secrets or fee quotes

### POST `/api/v1/orders/preview`

- Access: authenticated customer flow
- Description: preview checkout totals using the current active cart, selected shipping address, and optional selected carrier
- Request body:
  - `CreateOrderRequest`
- Response:
  - `ApiResponse<OrderPreviewResponse>`
- Current service behavior:
  - uses the customer's active cart and validates address ownership
  - defaults `paymentMethod` to `COD` when omitted
  - when `carrierId` is omitted:
    - `shippingFee = 0`
    - `totalAmount = subTotal - discountAmount`
  - when `carrierId` is provided:
    - resolves the carrier through `CarrierCheckoutService`
    - calculates shipping fee server-side via the provider abstraction
    - applies the quote to `shippingFee` and `totalAmount`
    - returns a carrier snapshot plus optional `shippingServiceName` and `deliveryEstimate`
  - when `voucherCode` is provided, the backend validates it against the active cart and returns the calculated discount in `discountAmount`

### POST `/api/v1/orders`

- Access: authenticated customer flow
- Description: create order from active cart
- Required header: `Idempotency-Key: <unique-string>` (max 100 chars). Missing or blank key returns `400 IDEMPOTENCY_KEY_REQUIRED`. Same key + same payload returns the original order without re-executing checkout.
- Request body:
  - `CreateOrderRequest`
- `confirmationToken`: send the opaque token from the latest successful Preview for this cart and checkout selection. Create recalculates the financial terms before committing any order, payment, reservation, voucher usage or audit.
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<OrderResponse>`
- Current service behavior:
  - `paymentMethod` defaults to `COD` when omitted
  - `COD` orders start at `PENDING`
  - `ONLINE` orders start at `AWAITING_PAYMENT`
  - when `carrierId` is provided, the backend recalculates shipping fee server-side during checkout and persists the selected carrier snapshot on the order
  - when `carrierId` is omitted, the order is still created with `shippingFee = 0`
  - stock is reserved during order creation
  - when `voucherCode` is provided, the backend validates and atomically redeems it against the active cart; the order snapshots the validated code and discount
  - the persisted order snapshot includes `carrierId`, `carrierCode`, `carrierName`, and `carrierProviderType` when a carrier was selected

A successful Preview can include `confirmationToken`. The token is signed, bound to the customer and checkout terms, and requires no Preview write. It does not reserve price, inventory, or voucher usage. With `app.checkout.confirmation-required=true`, Create returns `409 CHECKOUT_PRICE_CHANGED` when confirmation is missing or stale. Any supplied token is verified regardless of the rollout setting. Refresh Cart and Preview, display the current breakdown or voucher error, and ask the customer to confirm again with a new key. Internal configuration revisions alone do not require new confirmation.

Create scopes `Idempotency-Key` to the authenticated customer and action. With the same request, including the same token, a completed retry returns the original order. A different request with the same key returns `409 IDEMPOTENCY_KEY_CONFLICT`. A concurrent in-progress request can return `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`; retry the original request with the same key. Failed checkout transactions leave no order/payment/reservation/voucher usage and can be retried with the original payload. Resolve a successful checkout before initiating an external online payment using the payment endpoint's separate idempotency key.

### GET `/api/v1/orders`

- Access: authenticated customer flow
- Description: list orders owned by the current customer
- Optional filters:
  - `status`: legacy single status
  - `statuses`: comma-separated set of order statuses (up to eight). If `status` is provided too, both filters apply.
  - `createdFrom`: inclusive creation date in the stored order timestamp calendar, `YYYY-MM-DD`
  - `keyword`: up to 100 characters. Matches part of an order code or a purchased product name snapshot, case-insensitively. Whitespace-only input is ignored and wildcard characters are treated as literals.
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
  - repository query orders by `createdAt DESC`
- Response:
  - `ApiResponse<PagedResponse<OrderListItemResponse>>`
  - `itemsPreview` contains up to three order item representations in stable creation order.
  - `remainingItemLines` counts product lines omitted from the preview. `totalItems` continues to count units across the entire order.

### GET `/api/v1/orders/{id}`

- Access: authenticated customer flow
- Description: get one owned order
- Response:
  - `ApiResponse<OrderResponse>`

### POST `/api/v1/orders/my/{id}/cancel`

- Access: authenticated customer flow
- Description: cancel own order
- Response:
  - `ApiResponse<OrderResponse>`
- Current service behavior:
  - customer cancellation is allowed only while the order can transition to `CANCELLED`
  - self-cancellation applies to `PENDING` or `AWAITING_PAYMENT`; the service blocks `CONFIRMED` and paid online orders
  - derive customer action visibility from order and payment status and refresh order detail if the cancellation request fails
  - checkout captures the shipping address, recipient, items and charges for the order. Editing a saved address does not change an existing order
  - after the API confirms `CANCELLED`, customers can place a new order through checkout with current pricing, shipping, voucher eligibility and availability
  - if self-cancellation is unavailable, direct the customer to support. A cancellation does not automatically refund a payment

---

## 8. Payment flow

### DTOs

- `InitPaymentRequest`
  - `provider`: optional
  - `returnUrl`: optional
- `PaymentCaptureRequest`
  - `provider`: required — provider name (e.g., `PAYPAL`), case-insensitive
  - `providerToken`: required — provider-assigned order token from the redirect URL (max 200 chars)
- `PaymentCallbackRequest`
  - `orderCode`: required
  - `status`: required string
  - `providerTxnId`: optional
  - `provider`: optional
  - `payload`: optional
- `PaymentResponse`
  - `id`, `orderId`, `orderCode`, `paymentCode`
  - `method`, `status`, `amount`, `paidAt`, `createdAt`
  - `paymentUrl` — web redirect URL for the payment gateway (null for COD, null after payment settled)
  - `deeplink` — mobile app deeplink (MoMo only; null for providers that don't support it)
  - `qrCodeUrl` — raw QR code data string to encode as a QR image (MoMo only; null for others)
  - `transactions`
- `TransactionResponse`
  - `id`, `transactionCode`, `status`, `amount`
  - `method`, `provider`, `providerTxnId`
  - `referenceType`, `referenceId`, `note`
  - `createdAt`

### GET `/api/v1/payments/order/{orderId}`

- Access: authenticated customer flow
- Description: get payment for an owned order
- Response:
  - `ApiResponse<PaymentResponse>`

### POST `/api/v1/payments/order/{orderId}/initiate`

- Access: authenticated customer flow
- Description: initiate or retry online payment
- Required header: `Idempotency-Key: <unique-string>` (max 100 chars). Missing or blank key returns `400 IDEMPOTENCY_KEY_REQUIRED`. Same key + same payload returns existing payment without re-initiating. After a FAILED payment, the same key retries the payment.
- Request body:
  - optional `InitPaymentRequest`
  - if the body is omitted, the controller creates an empty request object internally
- `confirmationToken`: send the opaque token from the latest successful Preview for this cart and checkout selection. Create recalculates the financial terms before committing any order, payment, reservation, voucher usage or audit.
- Current HTTP status:
  - `201 Created`
- Response:
  - `ApiResponse<PaymentResponse>`
  - `paymentUrl` is populated for all online providers
  - `deeplink` and `qrCodeUrl` are populated when using the MoMo provider
- Current service behavior:
  - order must belong to the current customer
  - order payment method must be `ONLINE`
  - existing `PENDING` or `INITIATED` payment returns existing record
  - existing `FAILED` payment is retried
  - terminal processed states are rejected
- Supported providers:
  - `MOMO` — active when `app.payment.momo.enabled=true`; amount must be 1,000–50,000,000 VND
  - `PAYPAL` — active when `app.payment.paypal.enabled=true`; uses PayPal Orders API v2 with USD provider orders. Orders and the customer-facing `amount` remain VND. The backend converts using its configured VND-per-USD rate and snapshots the USD amount, currency, and rate for reconciliation. After initiation the frontend redirects to PayPal; upon return, call the capture endpoint below with the `?token=` param.
  - `MOCK` — dev/test only; active when `app.payment.mock.enabled=true`
- PayPal frontend routes:
  - Approval return: configured via `app.payment.paypal.return-url` (default `http://localhost:5173/payment/paypal/return`)
  - Cancellation: configured via `app.payment.paypal.cancel-url` (default `http://localhost:5173/payment/paypal/cancel`)

### POST `/api/v1/payments/order/{orderId}/capture`

- Access: authenticated customer flow
- Description: capture an authorized online payment after the customer returns from the provider. For PayPal, this must be called with the `token` query parameter from the PayPal redirect URL.
- Request body:
  - `PaymentCaptureRequest`
  - `provider`: e.g. `PAYPAL`
  - `providerToken`: the provider order ID (for PayPal, the `?token=` value from the redirect URL)
- Response:
  - `ApiResponse<PaymentResponse>`
- Current service behavior:
  - order must belong to the current customer
  - order payment method must be `ONLINE`
  - payment already `PAID` → returns existing record (idempotent)
  - payment status must be `INITIATED` or `PENDING` to be capturable
  - `providerToken` is verified against the stored `providerOrderId` to prevent substitution attacks
  - on `COMPLETED` capture → payment `PAID`, order `paymentStatus = PAID`
  - on failed capture → payment `FAILED`, order `paymentStatus = FAILED`
  - pessimistic row lock prevents duplicate concurrent captures

### POST `/api/v1/webhooks/payment/PAYPAL`

- Access: **public** — called server-to-server by PayPal. No auth token required.
- Description: PayPal webhook notification receiver. Verifies the signature using PayPal's Webhooks API v1 before processing. Idempotent on duplicate `providerTxnId`. Returns `HTTP 200` as required by PayPal.
- Required headers (all passed by PayPal):
  - `PAYPAL-AUTH-ALGO`, `PAYPAL-CERT-URL`, `PAYPAL-TRANSMISSION-ID`, `PAYPAL-TRANSMISSION-SIG`, `PAYPAL-TRANSMISSION-TIME`
- Supported event types:
  - `PAYMENT.CAPTURE.COMPLETED` → marks payment PAID (if not already)
  - `PAYMENT.CAPTURE.DENIED` / `PAYMENT.CAPTURE.DECLINED` → marks payment FAILED
  - Other events (e.g., `CHECKOUT.ORDER.APPROVED`) → logged and ignored
- Security: signature verified via PayPal's `/v1/notifications/verify-webhook-signature` API; invalid signatures are rejected before any DB mutation.

### POST `/api/v1/webhooks/payment/{provider}`

- Access: **public** — called server-to-server by non-PayPal gateways (MoMo, VNPay, etc.).
- Description: generic gateway IPN/webhook receiver. Signature is verified internally via the registered provider. Returns `HTTP 204 No Content` as required by MoMo IPN spec.
- Required header: `X-Signature: <signature-value>`

---

## 9. Voucher validation

### DTOs

- `ValidateVoucherRequest`
  - `orderAmount`: required, decimal >= 0.01
  - `productIds`: optional list
  - `categoryIds`: optional list
  - `brandIds`: optional list
- `ValidateVoucherResponse`
  - `voucherCode`, `promotionName`
  - `discountType`, `discountValue`
  - `discountAmount`, `orderAmount`, `finalAmount`

### POST `/api/v1/vouchers/{code}/validate`

- Access: authenticated customer flow
- Description: validate voucher and preview discount
- Request body:
  - `ValidateVoucherRequest`
- Response:
  - `ApiResponse<ValidateVoucherResponse>`
- Note:
  - the authenticated customer's active cart supplies quantities, prices, and product/category/brand context. Legacy request body amounts and IDs do not determine the quote.
  - merchandise from eligible lines supplies the minimum spend and discount base. Shipping is excluded. The response order amount and final amount describe all cart merchandise before and after the voucher.
  - order preview and order creation use the same voucher calculation. Checkout records the eligible lines, discount allocation, and net merchandise amounts for the order.
  - it does not record voucher usage

---

An exchange replacement can appear in the order history with paymentMethod EXCHANGE, paymentStatus NOT_REQUIRED, and replacementForOrderId on order detail. It has no separate payment, voucher redemption, or sales invoice.

### POST `/api/v1/orders/{orderId}/returns`

- Authenticated customer submits a post-delivery complaint against an owned order.
- Send an `Idempotency-Key` header and a body with `reason`, `note`, and `items` containing `orderItemId` and `quantity`.
- Supported reasons are `DEFECTIVE`, `WRONG_ITEM`, `MISSING_ITEM`, `NOT_AS_DESCRIBED`, and `CHANGED_MIND`. A discretionary request includes `originalCondition` and, for sealed-only products, `unopened`. Eligibility uses the order-item policy snapshot.
- Product detail exposes `returnPolicy`. Checkout preview exposes `returnPolicies[]` with `variantId` and `policy`, so clients can show restrictions before submission.
- Orders with a delivery timestamp accept requests within 14 days of delivery. Delivered orders with a missing timestamp enter `PENDING_DELIVERY_VERIFICATION`.
- The response contains the return record and submitted items. Submission reserves claimable quantity and leaves the original delivery history and payment intact.

### GET `/api/v1/orders/{orderId}/returns`

- Returns `eligibleItems[]` with `orderItemId`, `availableQuantity`, `allowedReasons[]` and `unopenedRequiredForChangedMind`, and `requests[]` with existing return summaries.
- An empty eligibility list means no new request can be made at the time of the read. Existing requests remain visible. The submission endpoint revalidates the policy and quantity.

### GET `/api/v1/orders/{orderId}/returns/{returnId}`

- Returns `request`, `timeline[]` (persisted status and time), reverse `tracking` when recorded, `inspection[]`, linked `refund` and `exchanges[]` with any replacement order ID.
- Both reads require order ownership. Refund status reflects the linked refund record independently of the return status. Internal tracking evidence, actors, and notes from Admin operations are omitted.

## 10. Shipment tracking

### DTOs

- `ShipmentResponse`
  - `id`, `orderId`, `orderCode`, `shipmentCode`
  - `carrierId`, `carrierCode`, `carrierProviderType`
  - `carrier`, `carrierShipmentId`, `trackingNumber`
  - `providerStatus`, `providerTrackingUrl`, `status`
  - `estimatedDeliveryDate`, `deliveredAt`
  - `shippingFee`, `note`
  - `events`
  - `createdAt`, `updatedAt`
  - pickup location is provider-internal; it is not exposed to customer shipment responses
  - internal booking attempt keys, carrier costs, and override audit details are omitted from the customer response
- `ShipmentEventResponse`
  - `id`, `status`, `location`, `description`, `eventTime`

### GET `/api/v1/shipments/order/{orderId}`

- Access: authenticated customer flow
- Description: get shipment for an owned order
- Response:
  - `ApiResponse<ShipmentResponse>`

### POST `/api/v1/shipments/webhook/ahamove`

- Access: public server-to-server endpoint
- Description: AhaMove shipment status callback receiver. Verifies the configured shared webhook token before any shipment mutation, ignores duplicate events idempotently, and stores sanitized webhook logs for valid requests.
- Current HTTP status:
  - `204 No Content`
- Security:
  - accepts one of `X-Webhook-Token`, `apikey`, or `Authorization: Bearer <token>`
  - invalid token/signature is rejected with `CARRIER_WEBHOOK_SIGNATURE_INVALID`

---

## 11. Invoice access

### DTOs

- `InvoiceResponse`
  - `id`, `invoiceCode`, `status`, `issuedAt`, `dueDate`, `notes`
  - `orderId`, `orderCode`, `paymentMethod`, `paymentStatus`, `paidAt`
  - `customerName`, `customerEmail`, `customerPhone`
  - `billingStreet`, `billingWard`, `billingDistrict`, `billingCity`, `billingPostalCode`
  - `items`
  - `subTotal`, `discountAmount`, `shippingFee`, `totalAmount`, `voucherCode`
  - `createdAt`
- `InvoiceItemResponse`
  - `variantId`, `productName`, `variantName`, `sku`
  - `unitPrice`, `salePrice`, `effectivePrice`
  - `quantity`, `lineTotal`

### GET `/api/v1/invoices/order/{orderId}`

- Access: authenticated customer flow
- Description: get invoice for an owned order
- Returns `INVOICE_NOT_FOUND` when the owned order has no issued invoice yet.
- Invoice `status` values: `ISSUED`, `PAID`, `PARTIALLY_REFUNDED`, `REFUNDED`, `VOIDED`.
- This endpoint returns invoice data for a browser print view; it does not generate a PDF download.
- Response:
  - `ApiResponse<InvoiceResponse>`

---

## 12. Reviews

The [review image contract](review-media-contract.md) documents upload, `mediaAssetIds`, attachment metadata and read permissions under BE #116.
The [private asset contract](private-asset-storage.md) covers optional review videos, resumable uploads and private return PDFs under BE #47.

### DTOs

- `CreateReviewRequest`
  - `orderItemId`: required
  - `rating`: required, 1 to 5
  - `comment`: optional, max 2000
- `ReviewFilter`
  - `status`
  - `productId`
  - `customerId`
  - `minRating`
  - `maxRating`
- `ReviewResponse`
  - `id`
  - `customerId`, `customerName`
  - `productId`, `productSlug`, `productName`, `brandName`, `productImageUrl`
  - `variantId`, `variantName`, `sku`
  - `orderItemId`, `orderId`
  - `rating`, `comment`
  - `status`, `adminNote`, `moderatedAt`, `moderatedBy`
  - `createdAt`, `updatedAt`

### POST `/api/v1/reviews`

- Access: `CUSTOMER` role
- Description: create review for an owned completed order item
- Request body:
  - `CreateReviewRequest`
- Current HTTP status:
  - `200 OK`
- Response:
  - `ApiResponse<ReviewResponse>`
- Current service behavior:
  - order item must belong to the current customer
  - parent order must be `COMPLETED`
  - one review per order item
  - new reviews start as `PENDING`

### GET `/api/v1/reviews/my`

- Access: `CUSTOMER` role
- Description: list my reviews
- Optional filter: `rating` (integer 1 through 5), applied before pagination.
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
  - repository query orders by `createdAt DESC`
- Response:
  - `ApiResponse<PagedResponse<ReviewResponse>>`

### GET `/api/v1/reviews/my/rating-counts`

- Access: `CUSTOMER` role
- Returns `ApiResponse<List<RatingCount>>`. Each entry contains `rating` and `count` for the current customer's non-deleted reviews, including reviews awaiting moderation. Ratings with zero reviews are omitted.

### GET `/api/v1/reviews/my/order-items?orderId={id}`

- Access: `CUSTOMER` role
- Response: `ApiResponse<List<UUID>>` containing IDs of the current customer's already reviewed items for the specified order. Soft-deleted reviews still occupy their order item's review slot.
- Unknown and other customers' order IDs both return an empty list. This lookup does not replace the ownership, completion or duplicate checks on review creation.

### GET `/api/v1/reviews/product/{productId}`

- Access: authenticated
- Description: list approved, non-deleted reviews for one product
- Filters:
  - practical filters: `minRating`, `maxRating`
  - the service overrides:
    - `productId` from the path
    - `status=APPROVED`
    - `isDeleted=false`, `includeDeleted=false`
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
- Response:
  - `ApiResponse<PagedResponse<ReviewResponse>>`

---

## 13. Notifications

### DTOs

- `NotificationResponse`
  - `id`, `type`, `title`, `body`
  - `referenceId`, `referenceType`
  - `read`, `readAt`, `createdAt`
- `UnreadCountResponse`
  - `count`

### GET `/api/v1/notifications`

- Access: `CUSTOMER` role
- Description: list my notifications
- Pagination:
  - `page`, `size`, `sort`
  - controller default: `size=20`
  - repository query orders by `createdAt DESC`
- Response:
  - `ApiResponse<PagedResponse<NotificationResponse>>`

### GET `/api/v1/notifications/unread-count`

- Access: `CUSTOMER` role
- Description: get unread count
- Response:
  - `ApiResponse<UnreadCountResponse>`

### PATCH `/api/v1/notifications/{id}/read`

- Access: `CUSTOMER` role
- Description: mark one notification as read
- Response:
  - `ApiResponse<NotificationResponse>`

### PATCH `/api/v1/notifications/read-all`

- Access: `CUSTOMER` role
- Description: mark all notifications as read
- Response:
  - `ApiResponse<Void>`


### Shipment milestone reconciliation (Issue #67)

See [carrier lifecycle and exception contract](carrier-integration-flow.md#shipment-milestone-reconciliation-issue-67).
Shipment responses add nullable `attention` (DELIVERY_FAILED, CARRIER_CANCELLED,
RETURNED_HANDLING), available to Admin and the owning Customer. Booking does not
mark the order SHIPPED; pickup does. COD collection remains a separate action.

### Size guide and assigned catalog badges

- Both product-detail lookups may return `sizeGuide`. It contains `id`, `name` and `content` with `measurement` (`BODY` or `GARMENT`), ordered `columns`, ordered `rows`, and optional HTTPS `measurementImageUrl` and `notes`.
- Each column uses `{ key, label, unit }` with unit `CM`, `IN` or `KG`. Each row uses `{ size, values }`, keyed by column key. A cell `{ min, max? }` is either a fixed value or an inclusive range. Absence of `sizeGuide` hides the action. This information is advisory. Cart and inventory continue using catalog variant IDs.
- The server resolves active guides in order Product → Category + Brand → Brand → Category → Shop default. Within a category scope the lower configured assignment priority wins, followed by category sort order and slug.
- Product detail may contain `badges` with up to two `{ code, label }` entries. Product list items may contain a single `badge` of the same shape. These are explicitly assigned and active. Price and inventory states come from their own contract. `featured` continues to control product discovery.
- The product detail shipping note describes when the existing quote is calculated. The checkout quote exposes `shippingFee` and an optional approved `deliveryEstimate` sourced from an explicitly matched SLA. `estimatedDeliveryDate` belongs to shipment tracking. PDP omits an inclusive-VAT label because the catalog does not provide VAT applicability. Cart and Order Preview use the separate optional metadata below.

### Checkout delivery estimates

Checkout continues to return the selected service and Backend fee. New ETA values are omitted until an approved provider or administrative two-level destination route can be verified. Previously recorded estimate snapshots remain available on their orders. See [delivery estimate rollout](checkout-order-operations.md#delivery-estimates).


## Cart free shipping and VAT (#34)

See [Cart shipping and VAT presentation](cart-free-shipping-and-vat.md) for optional Cart, voucher validation and Order Preview fields and the applied shipping snapshot.

## Shipping policy (#88)

See [Shipping policy API](shipping-policy.md#api) for versioned publication, live visibility and permissions.

See also [Vietnam province/ward lookup](address-catalog.md) for the independent reference-data APIs.

## Loyalty Redemption

Xem [hợp đồng đổi quà và lịch sử điểm](loyalty-redemption-api.md) và [OpenAPI](loyalty-redemption-openapi.yaml).
