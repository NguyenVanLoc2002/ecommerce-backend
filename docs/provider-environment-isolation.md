# Provider configuration and environment isolation

BE #153 applies the active Spring profile to the effective payment, carrier and SMTP configuration. The application validates persisted enabled providers before it serves traffic. Payment and AhaMove resolve and validate again at the point of use. Admin writes validate the candidate before saving or probing it.

## Precedence

1. Select a single environment with `SPRING_PROFILES_ACTIVE`. Standard Spring property-source precedence applies. Command-line and system overrides take precedence over ENV. ENV takes precedence over profile and imported properties. Java defaults fill unbound fields.
2. MoMo and PayPal take the enabled flag from the DB row when one exists. Nonblank DB fields and decrypted credentials override their Spring fallbacks. A disabled row can override an enabled Spring setting. Configure the payment AES key before storing credentials through Admin.
3. An enabled AhaMove DB row activates the carrier. The `APP_CARRIER_AHAMOVE_ENABLED` opt-in asserts that at least one enabled row exists. An unset or false flag preserves DB-managed activation. A selected warehouse supplies the pickup address and contact. For ordinary carrier operations the remaining precedence is typed DB columns, supported legacy JSON fields, then Spring fallbacks. The dedicated Admin integration and connection test require explicit DB/entered account fields. A deployed webhook token comes from encrypted DB storage or ENV. Supply the carrier AES key when managing encrypted fields through Admin.
4. Validate the result against the active profile. Staging matches the resolved credentials and webhook identifiers to deployment-confirmed test values, even when the DB was the source of those fields. Staging requires public callbacks and returns to match an origin in the deployment allowlist. Failed decryption of enabled DB credentials stops resolution and prevents silent fallback.
5. Mock providers, SMTP, JWT, refresh cookies, CORS, and the carrier webhook public base URL come from Spring configuration.

## Environment matrix

| Setting | Dev | Staging | Prod | Test |
| --- | --- | --- | --- | --- |
| Mock Payment and Mock Carrier | Explicit opt-in | Rejected | Rejected | Explicit test fixture or opt-in |
| MoMo, PayPal, AhaMove | Known sandbox endpoints | Known sandbox endpoints and deployment-confirmed test account | Explicit approved live endpoints and complete accounts | Sandbox or loopback mock server |
| Callback, webhook, return | Public HTTPS or local loopback HTTP(S) | Public HTTPS on an approved origin | Public HTTPS with a non-placeholder DNS name | Same URL policy as dev |
| CORS | Explicit origins or localhost default | Explicit public HTTPS origins | Explicit public HTTPS origins | Local origins and HTTPS `.test` fixture origins |
| Refresh cookie | Local defaults, Secure required with SameSite=None | Secure and HttpOnly | Secure and HttpOnly | Local test defaults |
| SMTP | Disabled by default. Enable only after confirming test delivery | Disabled by default. Confirm isolated SMTP delivery and require authenticated STARTTLS | Disabled by default. Enabled SMTP requires authenticated STARTTLS | Local SMTP fixture |
| JWT, AES, DB, Redis, R2 | Use dev resources and keys | Provision staging-only resources and keys | Use production resources and keys | Synthetic values and disposable resources |

Payment requires `TEST` (MoMo) or `SANDBOX` (PayPal) outside production, and `PROD` or `LIVE` respectively in production. AhaMove selects the environment from its approved endpoint. Current sandbox defaults are `https://test-payment.momo.vn/v2/gateway/api/create`, `https://api-m.sandbox.paypal.com`, and `https://partner-apistg.ahamove.com`. Manual carrier fulfillment continues without an external adapter. GHN and GHTK have enum values and no external adapter in this release.

## Deployment values

The [Compose template](../.env.example) lists available variables. Keep production and staging secret-store scopes separate.

| Area | Set before enabling |
| --- | --- |
| MoMo | `APP_PAYMENT_MOMO_ENABLED` when using ENV activation, plus `APP_PAYMENT_MOMO_ENVIRONMENT`, partner code, access key, secret key, create URL, redirect URL and IPN URL. |
| PayPal | `APP_PAYMENT_PAYPAL_ENABLED` when using ENV activation, plus `APP_PAYMENT_PAYPAL_ENVIRONMENT`, client ID, client secret, base URL, return/cancel URLs, webhook ID, brand name for deployed profiles, and positive `APP_PAYMENT_PAYPAL_CONVERSION_RATE_VND_TO_USD`. |
| AhaMove | Enabled Admin row with a provider account, store identity, service and effective pickup details. Supply the API key and webhook token via encrypted DB fields or ENV as appropriate. Set `APP_CARRIER_AHAMOVE_BASE_URL` or the equivalent DB field and `APP_CARRIER_WEBHOOK_PUBLIC_BASE_URL`. |
| Production endpoint approval | Set the applicable `APP_PROVIDERS_MOMO_LIVE_ENDPOINT`, `APP_PROVIDERS_PAYPAL_LIVE_ENDPOINT` or `APP_PROVIDERS_AHAMOVE_LIVE_ENDPOINT` using official provider onboarding information. These values are deployment controls and must agree with the resolved DB/ENV endpoints. Enter the AhaMove base URL before its `/v3` suffix. |
| Staging account confirmation | Set the applicable staging `APP_PAYMENT_MOMO_{PARTNER_CODE,ACCESS_KEY,SECRET_KEY}`, `APP_PAYMENT_PAYPAL_{CLIENT_ID,CLIENT_SECRET,WEBHOOK_ID}`, and `APP_CARRIER_AHAMOVE_{API_KEY,PHONE,WEBHOOK_TOKEN}` from confirmed sandbox accounts. Set `APP_PROVIDERS_STAGING_PUBLIC_ORIGINS` to the comma-separated staging frontend and webhook origins. An origin has scheme, host and optional port. |
| Shared payment URLs | `APP_PAYMENT_BASE_CALLBACK_URL` and `APP_PAYMENT_DEFAULT_RETURN_URL` select application-wide values when used. Mock Payment requires the callback base URL and can use the dev default. Deployed real providers can use their own required redirect and webhook settings. |
| SMTP | `APP_EMAIL_SMTP_ENABLED`, host, port, username, password and `APP_EMAIL_FROM`. For dev and staging set `APP_EMAIL_SMTP_SANDBOX_CONFIRMED=true` only when the account captures messages or restricts delivery to authorized test recipients. |
| Security | Set `JWT_SECRET` with at least 32 bytes and separate deployment keys for each enabled DB-managed provider group. Set `CORS_ALLOWED_ORIGINS` explicitly for deployed profiles. |

Only the deployment operator can verify resource ownership across environments. Before starting staging, allocate a different DB instance or database with a staging-only principal, Redis instance, R2 buckets and scoped tokens, application keys, SMTP account and public domains. For Compose, use a dedicated deployment project and isolated infrastructure. Keep existing R2 namespaces, signing settings and object keys. Disable payment and AhaMove integrations in an imported staging snapshot before boot. Clear imported encrypted credentials and legacy webhook tokens, replace provider settings with reviewed test values, and then enable integrations individually. Handle copied customer data through the existing staging data process.

If a deployed AhaMove configuration still depends on a plaintext webhook token in legacy JSON, rotate it into the encrypted field before enabling. To rotate the pinned staging webhook token, disable the integration, generate the replacement, update the staging secret and provider portal, restart with the updated secret, and re-enable. The Admin token-generation endpoint has an existing one-time delivery contract for the newly generated token.

## Validation and handoff

Run the provider and commerce suites with isolated MariaDB and Redis, synthetic credentials and test SMTP. Confirm Flyway validation and health for all four profiles. Keep `application-test.properties` on the test classpath. Treat confirmed test credentials as deployment inputs and keep them out of build logs, issue comments and example files.

BE #154 can use the current HikariCP, Redis, Tomcat and worker values as its baseline. BE #155 should confirm staging resource ownership, provider onboarding, webhook destinations and secret isolation before activation. The reusable Cloud launcher publication and fresh-instance verification remain tracked in [BE #150](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/150).
