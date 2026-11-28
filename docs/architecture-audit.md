# Backend architecture audit

## Scope and evidence

The audit starts at detached `90b8e3a` with the local checkout's 11 modified tracked files and two untracked work-in-progress documents copied into an isolated worktree. The baseline scan covered 650 production Java files across 28 domain packages, framework code and infrastructure. The final source inventory covers 668 Java files. The scans inventory package placement, direct imports, persistence calls, Spring stereotypes, transaction annotations, service size and cross-module access. Manual review followed the query chains, write and lock sequences, and the application entry points involved in the findings below.

The source graph represents explicit Java imports under `com.locnguyen.ecommerce.domains` to other domain packages. Its dependency counts include source imports to internal implementations and entities. The Maven check also analyzes compiled dependencies, including generated mapper code, implicit type references and signature dependencies. SQL table access, Spring wiring, runtime callbacks and reflection require separate review.

Use the existing acceptance criteria for VAT, shipping ETA, idempotency and checkout financial confirmation as regression anchors. The audit leaves promotion unification and return timeline work in their existing issue scope. [VAT #87](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/87), [ETA #88](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/88), [idempotency #92](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/92), [price confirmation #93](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/93), [promotion #94](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/94), [return timeline #96](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/96).

## Dependency graph and domain ownership

Each row lists outgoing edges from one node. The domain-only graph goes from **115 to 112** directed edges. The report includes outgoing edges from `common` and `infrastructure` to domains for review. The `carrier → addresscatalog` edge replaces Carrier's direct province SQL with a reference-data contract. Customer, User and Order stop importing Admin. Inventory stops importing Order.

| Node | Owns | Before | After |
| --- | --- | --- | --- |
| `address` | Customer-owned address CRUD and delivery address ownership | `customer`, `user` | `customer`, `user` |
| `addresscatalog` | Vietnam province and ward reference data | — | — |
| `admin` | Admin HTTP entry points and administrative coordination | `auditlog`, `auth`, `brand`, `carrier`, `catalogasset`, `category`, `customer`, `inventory`, `invoice`, `order`, `payment`, `product`, `productvariant`, `promotion`, `review`, `shipment`, `user` | `auditlog`, `auth`, `brand`, `carrier`, `catalogasset`, `category`, `customer`, `inventory`, `invoice`, `order`, `payment`, `product`, `productvariant`, `promotion`, `review`, `shipment`, `user` |
| `auditlog` | Audit entries and searchable history | — | — |
| `auth` | Registration, login, customer sessions and credential workflows | `auditlog`, `customer`, `user`, `verification` | `auditlog`, `customer`, `user`, `verification` |
| `brand` | Brand catalog records, assets and status | `auditlog`, `catalogasset`, `product` | `auditlog`, `catalogasset`, `product` |
| `carrier` | Carrier configuration, provider selection, quote policy, calendars and ETA rules | `auditlog`, `catalogasset`, `inventory`, `order`, `shipment`, `user` | `addresscatalog`, `auditlog`, `catalogasset`, `inventory`, `order`, `shipment`, `user` |
| `cart` | Active cart and its lines, cart validation and totals | `customer`, `inventory`, `order`, `product`, `productvariant`, `shippingpolicy`, `user` | `customer`, `inventory`, `order`, `product`, `productvariant`, `shippingpolicy`, `user` |
| `catalogasset` | Managed storage assets, upload lifecycle and associations | — | — |
| `category` | Category hierarchy and category catalog settings | `auditlog`, `catalogasset`, `product`, `returns` | `auditlog`, `catalogasset`, `product`, `returns` |
| `common` | Technical configuration, security, framework types and utilities | `user` | `user` |
| `customer` | Customer aggregate and customer filtering | `address`, `admin`, `user` | `address`, `user` |
| `idempotency` | Request claim, replay and cleanup | — | — |
| `infrastructure` | Storage, email, cache, messaging and external-provider adapters | `carrier`, `inventory`, `order`, `payment`, `shipment`, `verification` | `carrier`, `inventory`, `order`, `payment`, `shipment`, `verification` |
| `inventory` | Warehouses, stock levels, reservation locks and stock movements | `order`, `productvariant` | `productvariant` |
| `invoice` | Invoice lifecycle, accounting read data and external tax invoice evidence | `customer`, `order`, `user` | `customer`, `order`, `user` |
| `notification` | Notification persistence and customer inbox | `customer`, `user` | `customer`, `user` |
| `order` | Checkout, order lifecycle, order financial data and VAT snapshots | `address`, `admin`, `auditlog`, `carrier`, `cart`, `customer`, `idempotency`, `inventory`, `invoice`, `notification`, `payment`, `product`, `productvariant`, `promotion`, `returns`, `shipment`, `shippingpolicy`, `user` | `address`, `auditlog`, `carrier`, `cart`, `customer`, `idempotency`, `inventory`, `invoice`, `notification`, `payment`, `product`, `productvariant`, `promotion`, `returns`, `shipment`, `shippingpolicy`, `user` |
| `payment` | Payments, gateway callbacks, transactions, refunds and provider configuration | `customer`, `idempotency`, `invoice`, `order`, `user` | `customer`, `idempotency`, `invoice`, `order`, `user` |
| `product` | Products, media, attributes and storefront search | `auditlog`, `brand`, `catalogasset`, `category`, `productbadge`, `productvariant`, `returns`, `sizeguide` | `auditlog`, `brand`, `catalogasset`, `category`, `productbadge`, `productvariant`, `returns`, `sizeguide` |
| `productbadge` | Product badge assignments and storefront presentation | — | — |
| `productvariant` | SKU, sale price, attributes and variant lifecycle | `product` | `product` |
| `promotion` | Promotion configuration, voucher evaluation and redemption | `auditlog`, `customer`, `order`, `shippingpolicy`, `user` | `auditlog`, `customer`, `order`, `shippingpolicy`, `user` |
| `returns` | Return cases, exchange orchestration, refund allocations and evidence | `customer`, `inventory`, `notification`, `order`, `payment`, `productvariant`, `shipment`, `user` | `customer`, `inventory`, `notification`, `order`, `payment`, `productvariant`, `shipment`, `user` |
| `review` | Verified-purchase reviews and moderation | `auditlog`, `customer`, `notification`, `order`, `product`, `productvariant`, `user` | `auditlog`, `customer`, `notification`, `order`, `product`, `productvariant`, `user` |
| `shipment` | Shipment booking, state, delivery evidence and reconciliation | `auditlog`, `carrier`, `customer`, `order`, `user` | `auditlog`, `carrier`, `customer`, `order`, `user` |
| `shippingpolicy` | Published shipping policy and standalone free-shipping threshold | `user` | `user` |
| `sizeguide` | Size guide versions and storefront selection | — | — |
| `user` | Staff accounts, roles and account state | `admin`, `customer`, `verification` | `customer`, `verification` |
| `verification` | OTP issuance and verification | `user` | `user` |

Before, one domain strongly connected component contained 22 modules. After, the two strongly connected components contain 13 and 4 modules. Module names can appear in acyclic paths into these components.

- **Before (22)** — Address, Admin, Auth, Brand, Carrier, Cart, Category, Customer, Inventory, Invoice, Notification, Order, Payment, Product, ProductVariant, Promotion, Returns, Review, Shipment, ShippingPolicy, User and Verification.
- **After (13)** — Brand, Carrier, Cart, Category, Inventory, Invoice, Order, Payment, Product, ProductVariant, Promotion, Returns and Shipment.
- **After (4)** — Address, Customer, User and Verification.

Cross-owner repository imports, including Common and Infrastructure, decreased from **50 to 43**. Entity imports decreased from **145 to 139**. The remaining imports include JPA relationships and managed aggregate access. ArchUnit tracks the exact compiled class pairs for these dependencies.

## Findings and decisions

Source paths in this section are relative to `src/main/java/com/locnguyen/ecommerce`. Package descriptions refer to the initial checkout where a class has moved.

| Priority | Location and finding | Cause and impact | Refactor or follow-up |
| --- | --- | --- | --- |
| High | `domains/order/service/tax/OrderTaxEstimates.java` mixed checkout VAT resolution, finalization, row mapping, SQL and snapshot models | VAT changes could alter effective-date selection, transaction locks and confirmation-token inputs together | Extracted `OrderTaxRepository`, moved snapshot values to `OrderTaxSnapshots` and grouped the feature under `order.tax`. The one-query CTE, rate validation, lock sequence and immutable snapshot semantics are preserved. |
| High | `TaxConfigurationService`, `TaxInvoiceDocuments`, `ShippingPolicyService`, `FreeShippingPolicyService`, `ShippingCalendarService` and `DeliveryEstimateRuleService` embedded JDBC | Business policy, row mapping and write sequencing lived in the same class. Revision conflicts and replay evidence were exposed to accidental persistence changes | Extracted repositories by feature. Services retain authorization, schedule and overlap validation, error mapping, audit sequencing and transactions. Invoice configuration and evidence models have dedicated packages. |
| Medium | `domains/product/service/ProductSearchReindexService.java` built a JPA Criteria predicate in the service | The query construction was invisible to an import-only scan because the lambda parameter inferred its type | Moved the conjunction to `ProductSpecification.forSearchReindex()`. The same specification overload, pagination, predicates and soft-delete rules apply. Review the pre-existing self-invocation in `reindexAll()` separately before changing reindex transaction semantics. |
| High | `domains/payment/service/impl/PaymentRefundServiceImpl.java` used `EntityManager.refresh` | Stale managed refunds must be refreshed after the Order → Payment → Refund lock sequence | Spring Data fragment `PaymentRefundLock` / `PaymentRefundLockImpl` owns the same pessimistic refresh. The refund service keeps call ordering and its transaction annotations. |
| Medium | `domains/addresscatalog/AddressCatalog.java` used JDBC at the package root. Carrier ETA queried the same province table | Reference-data ownership and error translation were implicit | Extracted `AddressCatalogRepository` and public `AddressCatalog` service. Carrier preserves its province validation error using the Address Catalog contract. |
| High | `AdminUserFilter`, `AdminCustomerFilter`, `AdminOrderListItemResponse` imported by User, Customer and Order. `InventoryScheduler` invoked OrderHold from Inventory | DTO ownership followed the URL prefix, and the caller of a multi-module workflow lived in a participating module | Returned filters and response to their domain owners. Moved the scheduled coordinator to `order.checkout` and preserved one job, one schedule and the order of work. |
| High | `OrderServiceImpl` accesses Cart, Address and Inventory repositories. Payment and Shipment lock and modify managed Order entities. `VoucherServiceImpl` and Order used foreign read repositories | Commerce transactions grew through repository and entity reuse. The broad cycle spans order placement, payment, cancellation, returns and fulfillment | Moved voucher purchase count and order media read/selection to explicit owning contracts. Remaining managed writes need owner-specific transition contracts that preserve transaction and lock ordering. |
| High | `AhamoveWebhookService` reads Carrier and Shipment repositories and a Shipment implementation. `ShipmentBookingCoordinator`, `OrderCancellationService` and `ShipmentServiceImpl` read Carrier internals | Adapter, orchestration and persistence responsibilities cross caller and provider boundaries | Keep the existing webhook reconciliation contract guarded. Follow up with explicit Shipment reconciliation and Carrier configuration read contracts. Characterize retry, duplicate callback and cancellation race behavior before moving writes. |
| High | `OrderServiceImpl` (1,095 lines before, 1,066 after), `CarrierServiceImpl` (775), `InventoryServiceImpl` (647), `PaymentServiceImpl` (632), `VoucherServiceImpl` (540) | These services coordinate multiple use cases and blend data loading, policy and response composition. Changes can affect unrelated methods and require many mocks | Extracted image lookup and organized checkout policy. Next split along cohesive use cases: checkout assembly and response reads, carrier integration management, reservation lifecycle, payment settlement and voucher eligibility. Leave existing transactional entry points intact while extracting. |
| High | `Product`, `ProductVariant`, `Brand`, `Category` and `Customer` keep bidirectional or cross-module JPA mappings. `ProductServiceImpl` and `ProductVariantServiceImpl` directly use one another's internal classes | Shared ORM model created effective internal access and reverse dependencies. Removing mappings can change cascade, serialization and fetch behavior | Preserve mappings in this phase. Design catalog mutation contracts around product ownership, then remove reverse edges one at a time with fetch-plan and soft-delete tests. |
| Medium | Five admin lookups in Calendar, ETA, Shipping Policy, Tax Configuration and Tax Invoice directly queried User and repeated active account and role checks | Authorization details had drift risk, and feature services depended on User persistence | Shared the existing role/principal checks through `user.service.AdminActorLookup`. Feature services retain their permission sets and existing authentication boundaries. |
| Medium | `AdminUserServiceImpl`, `AdminCustomerServiceImpl`, `AuthServiceImpl`, `PasswordResetServiceImpl` and `OtpServiceImpl` directly use User or Customer internals | Administrative and identity workflows share persistence and specification type shapes | Prioritize module-owned account state and identity queries. Keep credential and account consistency checks within present transactions while replacing repository access. |
| Medium | `ReviewServiceImpl.createReview` loads a foreign Order item and evaluates owner/completion before creating a review tied to that managed item | Review owns moderation while Order owns proof of purchase. The relation shares persistence state | Introduce an Order-owned verified-purchase contract after adding tests for absent, foreign, incomplete and duplicate items. Preserve error ordering and the current FK. |
| Medium | `TaxConfigurationRepository.lockActiveProduct` and `DeliveryEstimateRuleRepository.findActiveWarehouse` still read another owner's tables. ETA selection also uses a cross-table join | Locking the same product row and reading route data in one statement are part of the existing consistency and performance contracts | Review the point queries with Product and Inventory. Treat the ETA SELECT as a documented read model until an equivalent one-statement plan is available. |
| Medium | Conventional controller packages already largely thin. `AccountController` checks authentication and `PaymentController` supplies an optional request body default | These branches implement HTTP/session handling. The clearest violations were endpoint classes in Tax, Carrier, Shipping Policy and Address Catalog feature roots | Moved seven feature controllers and added bytecode placement rules. Retained the HTTP-level branching and all endpoint signatures. |
| Medium | `common.security.CustomUserDetailsService` accesses User persistence. `common.config.AppProperties`, `AppConstants` and `ErrorCode` contain cross-feature properties or vocabulary | Shared framework roots can become an implicit business owner. Changes to error codes and configuration are externally observable | Keep existing security and error contracts. Favor feature-local config (for example `TaxSettings`) and owner lookup contracts when touching the shared roots. |
| Medium | `OrderTaxEstimates` validation, allocation and JSON handling remain in a 300+ line feature service. `TaxInvoiceDocuments` applies CSV escaping and export formatting | Remaining policy and representation work can obscure business changes even after extraction | Unit-test finalization reconciliation and CSV formatting boundaries before further extraction. Group pure policy by real use case. |
| Low | The former guide recommended interfaces and `Impl` everywhere. `CheckoutHoldPolicy`, `VatRateSchedule` and `MerchandiseVatSnapshot` were all in `service` | Package labels reflected convention more than responsibility. A mandatory interface can add indirection with no alternate implementation or collaboration boundary | Moved policy/model/calculator classes and documented when concrete services are sufficient. Keep meaningful existing ports such as CarrierProvider and PaymentProvider. |

The full internal-dependency inventory is machine-readable in `src/test/resources/architecture/internal-dependencies.txt`. The two module files in the same directory capture all compiled business-module edges and all edges participating in cycles. They contain 119 compiled module edges, including 50 cyclic edges, and 244 existing internal class pairs in total.

## Target packages and class inventory

Package paths here are relative to each module. The other domain package structures are unchanged in the scan.

| Module | Before files | After files | Before packages | After packages |
| --- | ---: | ---: | --- | --- |
| `addresscatalog` | 2 | 4 | (root) | controller, model, repository, service |
| `admin` | 30 | 27 | controller, dto, service, service/impl | controller, dto, service, service/impl |
| `carrier` | 47 | 49 | calendar, controller, dto, entity, enums, estimate, mapper, provider, repository, service, service/impl, specification | calendar/controller, calendar/model, calendar/repository, calendar/service, controller, dto, entity, enums, estimate/controller, estimate/dto, estimate/repository, estimate/service, mapper, provider, repository, service, service/impl, specification |
| `customer` | 4 | 5 | entity, enums, repository, specification | dto, entity, enums, repository, specification |
| `inventory` | 32 | 31 | dto, entity, enums, mapper, repository, service, service/impl, specification | dto, entity, enums, mapper, repository, service, service/impl, specification |
| `invoice` | 14 | 17 | controller, dto, entity, enums, mapper, repository, service, service/impl, specification, tax | controller, dto, entity, enums, mapper, repository, service, service/impl, specification, tax/config, tax/controller, tax/model, tax/repository, tax/service |
| `order` | 39 | 43 | controller, dto, entity, enums, mapper, repository, service, service/impl, service/tax | checkout, checkout/policy, controller, dto, entity, enums, mapper, repository, service, service/impl, tax/calculator, tax/config, tax/controller, tax/dto, tax/model, tax/repository, tax/service |
| `payment` | 54 | 56 | config, controller, dto, entity, enums, mapper, provider, repository, service, service/impl, specification | config, controller, dto, entity, enums, mapper, provider, repository, service, service/impl, specification |
| `product` | 46 | 47 | controller, dto, dto/attribute, entity, enums, mapper, repository, service, service/impl, specification | controller, dto, dto/attribute, entity, enums, mapper, repository, service, service/impl, specification |
| `shippingpolicy` | 6 | 9 | (root) | controller, model, repository, service |
| `user` | 16 | 18 | controller, dto, entity, enums, repository, service, service/impl, specification | controller, dto, entity, enums, repository, service, service/impl, specification |

| Refactor | Classes and reason |
| --- | --- |
| Address catalog | `AddressCatalog` → `service`, `AddressCatalogController` → `controller`, `AddressCatalogModels` holds the reference data, `AddressCatalogRepository` owns all reference queries. |
| Order tax | `TaxConfigurationController` → `tax.controller`, `TaxConfigurationService` and `OrderTaxEstimates` → `tax.service`, `TaxInputs` → `tax.dto`, `TaxSettings` → `tax.config`, `InclusiveVatCalculator` → `tax.calculator`, `VatRateSchedule`, `MerchandiseVatSnapshot` and new `OrderTaxSnapshots` → `tax.model`. `TaxConfigurationRepository` and `OrderTaxRepository` own statements and result mapping. |
| Invoice tax | `TaxInvoiceController` → `tax.controller`, `TaxInvoiceDocuments` → `tax.service`, `TaxInvoiceSettings` → `tax.config`, `TaxInvoiceModels` → `tax.model`, `TaxInvoiceRepository` checks invoice rows under lock and records/reloads evidence. |
| Carrier calendar | `ShippingCalendarController`, `ShippingCalendarService`, `ShippingCalendarAccess`, `ShippingCalendar` and `ShippingCalendarModels` move into the calendar feature's controller, service and model packages. `ShippingCalendarRepository` owns calendar and revision queries plus persistence serialization. |
| Carrier ETA | `DeliveryEstimateRuleController`, `DeliveryEstimateRuleService`, `DeliveryEstimateAccess` and `DeliveryEstimateModels` move to feature controller, service and DTO packages. `DeliveryEstimateRuleRepository` binds and runs rule queries including the ordered match and overlap locks. |
| Shipping policy | `ShippingPolicyController` and `FreeShippingPolicyController` → `controller`. Access and orchestration → `service`, request/response records → `model`. `ShippingPolicyRepository` and `FreeShippingPolicyRepository` own version, history and policy reads/writes. |
| Checkout | `CheckoutHoldPolicy` → `checkout.policy`. `CheckoutPricingConfirmation` and `InventoryScheduler` → `checkout`. Checkout calls `product.service.OrderImageLookup`, with the same variant and product-image fallback. |
| Admin DTOs | `AdminUserFilter` → User, `AdminCustomerFilter` → Customer, `AdminOrderListItemResponse` → Order. Admin HTTP handlers import the domain-owned types. |
| Cross-module reads | `AdminActorLookup` encapsulates User repository access and active admin checks. `OrderPurchaseHistory` supplies the completed-order count for `VoucherServiceImpl`. `OrderImageLookup` owns the image snapshot selection used by both checkout and exchange. |
| Refund JPA | `PaymentRefundLock` / `PaymentRefundLockImpl` extend the existing `PaymentRefundRepository` with the explicit managed refresh operation used by `PaymentRefundServiceImpl`. |

## Compatibility review

- **API and authorization.** Controller request mappings, methods, validation annotations, response component names, Spring Security configuration and error codes are preserved. A source comparison matched all 53 mapping, response-status and authorization annotation occurrences in the seven moved controllers. Admin account lookup uses the same authenticated principal, persisted status and admin role conditions. Each feature still checks its allowlist.
- **Database.** Schema, migrations, original indexes and entity mappings are preserved. All **57 JDBC SQL statement bodies** in the eight source classes matched the extracted statements after whitespace normalization. Parameters, optional lock suffixes, limit/offset, effective-date bounds, JSON shape and SQL update counts were reviewed separately. The product lock and the ETA warehouse read remain cross-table access.
- **Transactions.** Repository extraction adds no propagation boundary. VAT capture stays `MANDATORY`. Finalization locks order then existing final/estimate snapshots in the same transaction. ETA overlap validation follows the carrier lock. Policy optimistic revision updates still precede history. Refund refresh stays after Order and Payment locks. Checkout idempotency continues to use its existing transaction template and repository flush points.
- **Performance.** Checkout VAT uses one batched CTE read for the selected products, default and shipping category. Capture keeps the two batch reads. Cart preview's existing image behavior and ordering are preserved. The order snapshot still makes its existing per-line image lookup when enabled, with a fallback read when a variant image is unavailable. The change adds no query inside a loop. Cross-table joins and SQL operands preserve their original index opportunities. Performance evidence below distinguishes statement verification from latency measurement.
- **Client scope.** Changes are in the backend worktree. Request and response types preserve the existing field set used by Admin Web and Customer Web.

## Validation

- Initial `.\\mvnw.cmd verify` compiled production and tests. 709 tests discovered, 20 skipped by opt-in benchmark/lab conditions, 2 errors, 0 assertion failures. `EcommercePlatformApplicationTests` and `LegacyPaymentCallbackSecurityTest` attempted to run MariaDB Flyway V4 against H2 and failed at the `value` column. Both tests now use a local MariaDB Testcontainers fixture with Flyway enabled. The baseline MariaDB integration classes ran successfully.
- Final `mvn -B -ntp verify` succeeded and packaged the Spring Boot JAR. 715 tests discovered, 695 passed, 20 skipped, zero failures and zero errors. The five architecture rules passed. MariaDB coverage includes VAT capture/finalization, calendar and ETA configuration, shipping policy, checkout/idempotency, payment refund concurrency, shipment reconciliation and the two smoke tests that previously used H2.
- The default suite skips 17 opt-in HTTP lab tests, two opt-in checkout benchmark methods and one search performance test. The shared checkout benchmark runs separately below. Live providers and browser verification are outside the local test evidence.
- `spotless:check` passed on a standalone checkout at `df99719` with the refactor patch applied. Spotless's Git ratchet could not read the linked worktree directly. The temporary checkout retained the existing POM and ratchet settings. The patch also passed `git diff --cached --check` and `git apply --cached --check` against `origin/dev`.
- The Architecture GitHub workflow is defined for push and pull request events. The local Maven run exercised its test. GitHub execution awaits a pushed change.
- `AGENTS.md` is a local ignored file under the existing repository convention and was updated in the refactor worktree. The tracked architecture standard is linked from the README and domain overview. The local Claude-specific guide still describes the older mandatory service interface convention.

### Performance benchmark

The existing `MockPaymentCommerceLifecycleIntegrationTest#benchmarkSharedDataset` ran three sequential before/after comparisons on MariaDB 11.3. The first two comparisons seeded equivalent synthetic fixtures in separate containers and reversed the execution order on the second run. The third comparison measured both versions against the same loopback-only database and one dataset. Each case used 24 warm-up and 100 measured requests with one request at a time, a mock carrier and no live providers.

All 6,000 measured requests returned HTTP 200. The database read count stayed at **9 SELECTs per Cart request** and **13 per Order Preview request** for every cart size in all three comparisons. The table shows P95 in milliseconds before and after the change.

| Lines | Endpoint | SELECT/request | P95 first pair | P95 reversed pair | P95 shared dataset |
| ---: | --- | ---: | ---: | ---: | ---: |
| 1 | Cart | 9 | 57.425 → 55.682 | 56.846 → 59.641 | 96.686 → 113.522 |
| 1 | Preview | 13 | 128.884 → 76.238 | 68.355 → 73.189 | 129.650 → 226.835 |
| 5 | Cart | 9 | 108.508 → 64.920 | 49.126 → 52.704 | 121.862 → 87.870 |
| 5 | Preview | 13 | 94.332 → 94.265 | 62.004 → 67.821 | 91.880 → 63.642 |
| 10 | Cart | 9 | 69.031 → 117.328 | 51.841 → 52.027 | 142.223 → 52.147 |
| 10 | Preview | 13 | 68.761 → 91.966 | 60.966 → 66.749 | 103.205 → 120.572 |
| 20 | Cart | 9 | 51.123 → 62.932 | 50.894 → 54.922 | 86.011 → 123.909 |
| 20 | Preview | 13 | 71.024 → 78.971 | 67.728 → 67.465 | 84.160 → 105.976 |
| 50 | Cart | 9 | 55.152 → 101.878 | 52.973 → 58.294 | 118.471 → 93.841 |
| 50 | Preview | 13 | 70.406 → 103.064 | 65.961 → 66.808 | 119.978 → 119.917 |

P95 varied substantially between repeats of the same implementation. In the shared-dataset pair it increased in 5 scenarios and decreased in 5, with changes ranging from -63.3% to +75.0%. The scenarios with higher P95 in all three comparisons were Preview with 10 lines and Cart with 20 lines. Query-count parity is verified for this workload. Latency parity and the source of P95 variation remain unverified. The JDBC statement comparison and the diff show the same query inputs and no additional database calls on the measured paths.

The six measurement logs are `target/architecture-benchmark-{baseline,refactor,baseline-repeat,refactor-repeat,shared-baseline,shared-refactor}.log`. The full build log is `target/architecture-verify.log`.

## Remaining work

1. **High priority — payment, shipment and returns write ownership.** Start with the transaction graphs around Payment webhook resolution, order cancellation and shipment reconciliation. Introduce owner operations with IDs and typed results. Keep integration coverage for locking, duplicate callbacks, refunds, rollbacks and retries before migrating managed entities.
2. **High priority — catalog and identity cycles.** Remove reverse ORM relationships or DTO backedges incrementally after testing cascades, soft delete and fetch plans. Migrate auth/admin account access using narrow owner contracts. The ArchUnit cycle file records the remaining edges.
3. **High priority — split broad use-case services.** Preserve transaction entry points while extracting checkout reads and assembly, carrier integration configuration, reservation lifecycle and payment settlement. Keep per-feature responsibility and a small contract for each collaborating module.
4. **Medium priority — SQL ownership exceptions and aggregate references.** Move product and warehouse point reads to their owners with equivalent JDBC behavior. Preserve the optimized ETA match as one data access operation. Check `EXPLAIN` on representative data before changing these query plans.
5. **Medium priority — read performance coverage.** Existing per-line order-image reads, legacy JPA fetch paths, opt-in shared-data p99 benchmarks and production/carrier performance remain separate verification work.

The checks enforce the migration baseline and prevent unreviewed new edges. Existing cyclic and internal pairs listed in the fixtures remain architecture debt.
