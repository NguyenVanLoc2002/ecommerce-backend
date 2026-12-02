# Checkout and order operations

This guide covers order creation and replay, stock reservations, tax snapshots, delivery estimates, and Cart and Checkout Preview benchmark results.

- [Checkout confirmation and replay](#checkout-confirmation-and-replay)
- [Inventory lifecycle](#inventory-lifecycle)
- [VAT configuration and snapshots](#vat-configuration-and-snapshots)
- [Delivery estimates](#delivery-estimates)
- [Performance benchmark](#performance-benchmark)

## Checkout confirmation and replay

### Create Order

The unique constraint on customer, action and key already exists. The previous implementation flushed the duplicate insert and reloaded from the same failed JPA transaction. The first claim and duplicate recovery now use independent persistence contexts. During business execution the claim row stays locked through commit. An expired checkout claim can be replaced after a crashed worker. The old worker is fenced by its claim ID.

Checkout saves Order, initial COD Payment, inventory reservations, voucher usage, financial snapshots, the order-created audit and the successful idempotency reference in one transaction. The cart lock and existing stock validation remain in place. A confirmed retry returns that customer's order by ID, including when the original cart is gone. An in-progress retry can wait for the lock and replay after commit or receive IDEMPOTENCY_REQUEST_IN_PROGRESS. The existing key retention window remains in force (default 24 hours).

Online payment initiation stays a separate endpoint and action. The shared claim recovery applies to it. A stale PROCESSING online payment is not automatically reissued because provider state may be uncertain. Existing provider retry behavior for FAILED remains subject to its own contract. Mock lifecycle coverage does not certify reconciliation against an external provider.

### Pricing confirmation

Preview derives a stateless HMAC from the customer, checkout selection, variant quantities, normalized financial values, line discounts, shipping payable and qualifying benefit, plus effective VAT treatment/rates. It does not reserve inventory or capacity and does not write the token or tax snapshots. A policy revision change by itself leaves the signature unchanged. A change to tax treatment or tax rate invalidates confirmation even when the payable total is unchanged.

Create recomputes from server data and obtains a current shipping quote when a carrier is selected. It verifies the token before order creation, then checks the result again after locked voucher redemption in the same transaction. A financial mismatch or voucher becoming invalid returns CHECKOUT_PRICE_CHANGED and rolls back any tentative database changes. Customer Web fetches the current Cart and Preview, displays the new values or voucher error, and requires another explicit confirmation with a new key. Uncertain submissions reuse the same body, token and key inside the active checkout review session.

Deploy Backend token support followed by Customer Web. Existing Create clients can still omit the optional token while app.checkout.confirmation-required is false. Set app.checkout.confirmation-required=true in runtime configuration only after validating all active Create clients against the token contract. Any supplied token is verified during the rollout. Expiring older JWT signing material also invalidates unsubmitted confirmation tokens. Retrying a completed operation with its original payload still uses the stored idempotency result. No P0 migration is required.

### Scope

Shipping vouchers remain unsupported by the current calculator. When they are added under Issue #94, feed their per-fee effect and selected program into the confirmation terms and extend the snapshot and expiry tests. Existing V64 policies and financial snapshots remain in place.

## Inventory lifecycle

Tài liệu mô tả vòng đời tồn kho và các thao tác liên quan.

---

### 1. Inventory Model

Hệ thống quản lý tồn kho dựa trên ba chỉ số chính:

* **on_hand**: Tồn kho thực tế trong kho.
* **reserved**: Số lượng hàng đang được giữ tạm (chờ thanh toán, chờ giao).
* **available**: Số lượng thực tế có thể bán.

$$available = on\_hand - reserved$$



---

### 2. Stock Movement Types
Các loại biến động kho:
* **IMPORT**: Nhập kho.
* **EXPORT**: Xuất kho.
* **RESERVE**: Giữ hàng tạm thời.
* **RELEASE**: Giải phóng hàng đang giữ.
* **ADJUST**: Điều chỉnh kho (kiểm kê).
* **RETURN**: Hàng trả về.

---

### 3. Lifecycle Flow

#### 3.1. Import stock
* Tăng `on_hand`.

#### 3.2. Add to cart (Optional)
* Không giữ stock (tùy thuộc vào business rule, thường không tác động đến database ở bước này).

#### 3.3. Checkout
* Tạo bản ghi reservation.
* Tăng `reserved`.

#### 3.4. Order confirmed
* Giữ nguyên trạng thái `reserved`.

#### 3.5. Cancel order
* Giảm `reserved` (nhả hàng về lại `available`).

#### 3.6. Complete order
* Giảm `on_hand`.
* Giảm `reserved`.

---

### 4. Reservation Rule

Mỗi bản ghi reservation bao gồm:
* `variant_id`: Mã định danh sản phẩm.
* `quantity`: Số lượng giữ.
* `expires_at`: Thời gian hết hạn.

> **Lưu ý:** Nếu quá thời gian `expires_at` mà đơn hàng chưa hoàn tất → Hệ thống tự động **Release** (Auto release).

---

### 5. Validation
Các lỗi cần bắt khi xử lý tồn kho:
* `INVENTORY_NOT_ENOUGH`: Không đủ tồn kho.
* `VARIANT_OUT_OF_STOCK`: Sản phẩm đã hết hàng.

---

### 6. Concurrency Problem

**Vấn đề cần tránh:**
* **Oversell**: Bán quá số lượng tồn kho thực tế do nhiều người cùng mua một lúc.

**Giải pháp:**
* Khóa ghi theo cặp `variant_id`–`warehouse_id` trước khi kiểm tra và cập nhật tồn.
* Giữ hàng kiểm tra `available >= quantity`. Khi xuất đơn, lượng đã giữ của đơn được trừ khỏi cả `onHand` và `reserved`, vì vậy `available` giữ nguyên.
* Mỗi thay đổi tồn cập nhật `version` và ghi movement trong cùng transaction. Xem [hợp đồng Inventory Admin](admin-api-contract.md#5-inventory) để đối chiếu dấu, quyền và lỗi.

---

### 7. API Example
* `POST /api/v1/admin/inventories/adjust`: Điều chỉnh kho thủ công.
* `POST /api/v1/admin/inventories/reserve`: Giữ hàng cho đơn hàng.
* `POST /api/v1/admin/inventories/release`: Giải phóng hàng cho đơn hàng.

---

### 8. Database Rule
Theo DB guideline:
* **Unique constraint**: `(variant_id, warehouse_id)`.
* **No Cascade Delete**: Không xóa cứng các dữ liệu liên quan đến tồn kho.
* **Stock Movements Log**: Phải có bảng log để truy vết mọi biến động.

---

### 9. Audit & Tracking
* Lưu mọi bản ghi vào bảng `stock_movements`.
* Bắt buộc lưu kèm `reason` (Lý do thay đổi: nhập hàng, bán hàng, hoàn trả...).

---

### 10. Anti-pattern
* ❌ Update trực tiếp cột `available` (phải tính toán từ `on_hand` và `reserved`).
* ❌ Không sử dụng cơ chế reservation (dẫn đến tranh chấp khi thanh toán).
* ❌ Không log movement (gây khó khăn khi đối soát kho).

---

### 11. Future Improvement
* **Multi warehouse allocation**: Phân bổ tồn kho từ nhiều kho hàng khác nhau.
* **FIFO/LIFO stock**: Quản lý xuất nhập kho theo phương pháp nhập trước xuất trước hoặc nhập sau xuất trước.
* **Batch tracking**: Theo dõi hàng hóa theo lô sản xuất và hạn sử dụng.

## VAT configuration and snapshots

The price model uses existing VAT-inclusive gross totals. When estimates are enabled, the order creation transaction snapshots effective tax-rate revision, rate date, original amounts, eligible merchandise allocation and separated shipping tax. Shipping VAT is calculated on the fee charged to the customer. When the shopwide free-shipping policy waives the fee, the charged fee is zero and there is no shipping VAT line. The optional `freeShippingSnapshot` preserves the original carrier quote. Tax estimates do not modify the existing voucher, shipping fee, Order or Payment calculation.

### Admin APIs

The routes below use /api/v1/admin/tax. They require an active Admin or Super Admin account explicitly granted via app.tax.configurators UUIDs.

| Method | Path | Data |
| --- | --- | --- |
| GET | /categories | Tax category summaries and schedule revisions |
| POST | /categories | code, name, treatment (TAXABLE or NON_TAXABLE) |
| GET | /categories/{code} | Tax category with its current rate schedule |
| PUT | /categories/{code} | name, active |
| PUT | /categories/{code}/schedule | revision, rates [{fraction, effectiveFrom, effectiveUntil, active}] |
| GET, PUT | /assignments/{productId} | categoryCode, null for inherited shop default |
| GET | /audit/{subject}?before=0 | Latest 20 audit entries or previous entries before an audit ID |
| GET | /orders/{orderId}/estimate | currency, taxDate, gross, net, vat and immutable snapshot lines |

Rates are fractions (0.08 for 8%). Start is inclusive and end is exclusive. Use 2027-01-01 as the exclusive end for a period through 31/12/2026. A category row lock serializes schedule changes and protects old revisions from overwrites. Calculation checks both active category and exactly one effective rate. The contract keeps zero-rate and non-taxable treatments distinct.

### Rollout

- app.tax.order-estimates-enabled is false by default. Setting it to true requires complete configured coverage of the current date.
- app.tax.default-product-category defaults to STANDARD_REDUCIBLE when unset. Admin can override per Product. No per-SKU setup is necessary.
- app.tax.shipping-category must be assigned explicitly when a customer pays shipping.
- Default category identifiers are seeded. No effective rates, production public label or external invoice behavior are enabled.
- V62 is additive. Deploy in the agreed Flyway sequence after the #88 migrations.
- Each enabled estimate adds two indexed batch reads and one snapshot insert, plus the flush of already pending Order writes. Storefront list and detail reads are unaffected.
- The tax estimate is an interim record. It is not a final tax snapshot or an electronic invoice. Final transfer event, refund accounting, adjustment/replacement and production enablement require later validation.

The read-only `GET /orders/{orderId}/final` returns the separate final snapshot. The internal capture method requires an approved transfer event ID, timestamp and reference. Locking the Order serializes final capture. Replaying the same evidence returns the same snapshot. No application event is bound to this boundary pending confirmation. `app.tax.finalization-enabled` defaults to false.

### Dữ liệu kế toán và hóa đơn đã phát hành bên ngoài

Contract có thêm các đường dẫn dưới `/api/v1/admin/tax/invoices/{invoiceId}`:

- `GET /preparation` trả thông tin hóa đơn nội bộ, snapshot thuế chính thức và metadata hóa đơn đã ghi nhận, nếu có.
- `GET /preparation.csv` xuất dòng giá, chiết khấu, nhóm thuế, VAT và tổng từ snapshot chính thức.
- `PUT /external-record` lưu thông tin phát hành gồm `issuerReference`, `series`, `invoiceNumber`, `externalReference` và `issuedAt`. Retry cùng bằng chứng trả bản ghi đã có. Hóa đơn chỉ có một bản ghi gốc. Xung đột chứng từ trả 409.

Quyền xem và ghi nhận độc lập với quyền cấu hình thuế. Cấp UUID qua `app.tax.invoices.readers` và `app.tax.invoices.recorders`. Bật ghi nhận qua `app.tax.invoices.recording-enabled`, mặc định tắt. Phần này chuẩn bị và đối soát dữ liệu. Việc ghi metadata không phát hành chứng từ điện tử và không thay đổi trạng thái của hóa đơn nội bộ. Quy trình chứng từ điều chỉnh/thay thế và quyết toán refund chưa được kết nối.

## Delivery estimates

The previous city/district policy fallback has been removed. New delivery estimate rules use Backend province and ward codes, approved carrier service and warehouse, an effective period, a separate carrier calendar and a coverage reference.

Checkout continues to use the current provider name, service and priced fee. It omits new ETA values pending the coordinated two-level address cutover, provider validation and quote snapshot work. Order snapshots already persisted through V59 are read as recorded.

Ahamove v3 returns service and fee. The adapter does not interpret order_time or duration as delivery ETA. A real sandbox response is needed to confirm the reference event, time units and meaning of any ETA field. [Ahamove v3 Estimate Order Fee](https://developers-stg.ahamove.com/en/docs/api-reference/order-apis/estimate-order-fee)

See [delivery estimate rules](delivery-estimate-rules.md), [operating calendars](shipping-calendar.md) and [shipping policy publication](shipping-policy.md).

## Performance benchmark

Lượt đo cuối đạt ngưỡng P95 tăng tối đa 10% trên cả 10 kịch bản. Các lượt đo trước ghi lại quá trình tìm nguyên nhân và kiểm chứng tối ưu. [Backend PR #99](https://github.com/NguyenVanLoc2002/ecommerce-backend/pull/99)

### Lượt đo A/B ban đầu

Đo Backend dev `086a687` và implementation với cùng một container MariaDB 11.3, cùng giỏ hàng đã seed, thuế 8%, voucher tiền hàng cố định và carrier mock. Preview gửi cùng địa chỉ, carrier và mã. Cả hai dùng cùng harness Spring Boot MockMvc, Java 17, concurrency 1, 24 warm-up và 100 request đo cho mỗi route/kích thước. Mỗi bản chạy một JVM mới, theo thứ tự implementation rồi baseline. Bản baseline đọc dataset đã dùng để đo implementation và tắt Flyway để giữ nguyên schema lab có V64. Các lỗi HTTP và thời gian ở bảng dưới thuộc lượt chạy hoàn chỉnh. Lượt thăm dò trước đó gặp lỗi cấu hình carrier mock trên baseline, đã hiệu chỉnh trước lượt này.

| Số dòng | API | Baseline P50/P95/P99 (ms) | Implementation P50/P95/P99 (ms) | Δ P95 | SQL SELECT/request | Payload bytes |
| ---: | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | Cart | 32.853 / 45.572 / 49.867 | 44.419 / 66.712 / 90.525 | 46.4% | 7 → 10 | 748 → 974 |
| 1 | Preview | 41.105 / 52.274 / 53.602 | 39.932 / 59.645 / 80.493 | 14.1% | 14 → 15 | 579 → 892 |
| 5 | Cart | 34.949 / 44.212 / 47.346 | 32.081 / 39.970 / 43.613 | -9.6% | 11 → 10 | 2684 → 2910 |
| 5 | Preview | 72.454 / 103.733 / 112.095 | 41.043 / 48.690 / 56.748 | -53.1% | 22 → 15 | 899 → 1212 |
| 10 | Cart | 41.296 / 48.787 / 51.313 | 33.049 / 38.002 / 48.333 | -22.1% | 16 → 10 | 5106 → 5324 |
| 10 | Preview | 84.019 / 123.991 / 183.335 | 41.002 / 102.401 / 203.963 | -17.4% | 32 → 15 | 1301 → 1602 |
| 20 | Cart | 55.255 / 69.167 / 73.694 | 33.962 / 46.016 / 54.764 | -33.5% | 26 → 10 | 9954 → 10172 |
| 20 | Preview | 101.651 / 144.374 / 153.586 | 35.145 / 55.294 / 80.765 | -61.7% | 52 → 15 | 2101 → 2402 |
| 50 | Cart | 106.219 / 133.430 / 140.132 | 33.744 / 43.876 / 51.408 | -67.1% | 56 → 10 | 24500 → 24715 |
| 50 | Preview | 216.745 / 317.565 / 357.566 | 47.121 / 59.576 / 64.622 | -81.2% | 112 → 15 | 4501 → 4802 |

Cả hai bản có 0/100 lỗi HTTP cho mỗi kịch bản và 0 external API call. Preview dùng carrier mock trong tiến trình, Cart không dùng carrier. SQL đếm qua MariaDB `Com_select` nên gồm cả các lượt đọc JDBC ngoài Hibernate. Không có cache mới và không có số hit/miss. Dataset dùng nhiều biến thể của cùng sản phẩm để đo theo số dòng, chưa đại diện cho giỏ nhiều danh mục hoặc nhiều request đồng thời.

### Kết luận theo ngưỡng P95

- Cart 1 dòng tăng 46,4% (45,572 → 66,712 ms). Preview 1 dòng tăng 14,1% (52,274 → 59,645 ms). Hai trường hợp vượt ngưỡng +10%, nên performance gate chưa đạt.
- Giỏ 50 dòng giảm 67,1% P95 Cart và 81,2% P95 Preview. Cart giữ 10 SELECT và Preview giữ 15 SELECT ở mọi kích thước. Batch inventory loại bỏ mức tăng theo dòng trước đó.
- Ba lượt đọc cấu hình cố định là policy theo khóa chính, bộ gán nhóm thuế theo sản phẩm theo lô, và thuế suất hiệu lực theo nhóm theo lô. Preview dùng chung kết quả hai lượt đọc VAT cho summary và token. Cart 1 dòng tăng đủ ba SELECT. Preview 1 dòng tăng ròng từ 14 lên 15 SELECT sau khi đã tiết kiệm những lượt đọc cũ trong xử lý giỏ. Lượt này đo thời gian cả request, chưa đo riêng từng truy vấn. P99 Preview 10 dòng tăng dù P95 giảm, nên cần thêm lượt đảo thứ tự chạy để lượng hóa độ nhiễu.
- Ưu tiên đánh giá giảm hai lượt đọc VAT xuống một phép join theo tập sản phẩm và nhóm mặc định, đồng thời giữ nhận diện thiếu cấu hình, 0%, không chịu thuế và xung đột thuế suất. Một SELECT cho Free Shipping giữ tính nhất quán tức thời với thay đổi từ Admin. Cache bộ đọc cấu hình cần cơ chế invalidation theo commit và đồng bộ giữa instance. Không dùng cache cho kiểm tra hiệu lực hoặc số lượt voucher cuối cùng, inventory hoặc snapshot tài chính.
- GET Cart chỉ đọc tiến độ, VAT và tồn kho theo lô. Preview chỉ tính và cấp token, không ghi snapshot hay dùng lượt voucher. Create Order giữ kiểm tra tồn kho, redeem voucher và lưu snapshot trong transaction. Payment, Order, refund và invoice tiếp tục dùng dữ liệu đơn đã ghi. Kết quả benchmark chưa đại diện cho sandbox carrier hoặc provider thanh toán.

Log đầy đủ tại `target/issue34-ab2-baseline.log` và `target/issue34-ab2-candidate.log`. Harness dùng `MockPaymentCommerceLifecycleIntegrationTest#benchmarkSharedDataset` với system property `issue34.sharedBenchmark=true`.

### Lượt sau khi đồng bộ dev

Ba phiên chạy theo thứ tự ứng viên tối ưu VAT và Preview, dev đã merge `90b8e3a`, baseline trước #34 `086a687`. Cả ba dùng một MariaDB 11.3 và cùng dataset, carrier mock, voucher và thuế đã seed. Concurrency 1, 24 lượt warm-up và 100 request đo cho mỗi ô. Không có lỗi HTTP hay lượt gọi API bên ngoài.

| Dòng | API | Trước #34 P50/P95/P99 (ms) | Dev P50/P95/P99 (ms) | Tối ưu VAT và Preview P50/P95/P99 (ms) | SELECT trước / dev / tối ưu | Payload bytes trước / dev / tối ưu |
| ---: | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | Cart | 36.751 / 46.813 / 49.723 | 43.818 / 55.645 / 62.661 | 35.840 / 55.328 / 72.870 | 7 / 10 / 9 | 748 / 971 / 974 |
| 1 | Preview | 46.544 / 57.350 / 59.524 | 51.543 / 73.180 / 92.950 | 42.670 / 58.184 / 62.954 | 14 / 15 / 13 | 579 / 892 / 892 |
| 5 | Cart | 37.103 / 44.613 / 46.880 | 32.487 / 38.409 / 42.309 | 29.108 / 40.288 / 47.431 | 11 / 10 / 9 | 2684 / 2910 / 2910 |
| 5 | Preview | 67.211 / 81.190 / 86.020 | 44.752 / 52.499 / 54.471 | 39.147 / 46.244 / 50.627 | 22 / 15 / 13 | 899 / 1212 / 1212 |
| 10 | Cart | 48.054 / 66.975 / 82.492 | 33.599 / 39.244 / 44.768 | 32.043 / 37.966 / 51.066 | 16 / 10 / 9 | 5104 / 5322 / 5322 |
| 10 | Preview | 76.193 / 98.418 / 111.390 | 39.506 / 46.902 / 48.896 | 39.345 / 46.643 / 50.137 | 32 / 15 / 13 | 1301 / 1602 / 1602 |
| 20 | Cart | 54.911 / 71.414 / 76.673 | 31.221 / 36.853 / 44.355 | 28.283 / 32.791 / 35.523 | 26 / 10 / 9 | 9955 / 10173 / 10173 |
| 20 | Preview | 98.177 / 120.069 / 134.009 | 37.626 / 51.451 / 53.490 | 33.368 / 39.795 / 41.175 | 52 / 15 / 13 | 2101 / 2399 / 2399 |
| 50 | Cart | 107.955 / 150.231 / 170.614 | 36.218 / 45.063 / 49.837 | 37.989 / 49.313 / 53.687 | 56 / 10 / 9 | 24497 / 24715 / 24715 |
| 50 | Preview | 207.888 / 253.040 / 256.849 | 42.688 / 53.281 / 54.139 | 39.721 / 48.244 / 49.897 | 112 / 15 / 13 | 4501 / 4802 / 4802 |

Truy vấn VAT của Cart và Preview đọc mapping, thuế suất và nhóm mặc định trong cùng một statement. EXPLAIN trên MariaDB lab cho thấy join nhóm thuế dùng PRIMARY và tra lịch dùng PRIMARY theo nhóm và revision. Snapshot VAT tiếp tục dùng luồng hiện hành. Preview và báo giá Voucher dùng fetch graph theo mục đích định giá, tải danh mục cùng dòng hàng và bỏ join media. GET Cart dùng 9 SELECT và Preview dùng 13 SELECT qua các kích thước trong lượt này. So với baseline đo cùng lượt, Preview một dòng tăng 1,5% P95. Cart một dòng tăng 18,2%, nên tiếp tục thử gộp lượt đọc đầu Cart và item ở đường GET. Đường ghi và khóa Checkout giữ nguyên.

### Lượt cuối với truy vấn Cart đã gộp

Bản cuối tải Cart và dòng hàng cùng đồ thị dữ liệu Catalog ở đường GET. Hibernate có thể lặp một dòng khi join nhiều bản ghi media, nên các dòng trùng được loại trước khi tính số lượng và tổng tiền. Hồi quy kiểm tra mỗi dòng chỉ tính một lần, giữ sắp xếp theo thời điểm tạo. Đường ghi Cart và khóa tạo đơn vẫn sử dụng cách truy vấn cũ.

Ứng viên chạy trước baseline `086a687`. Cả hai dùng chung một MariaDB 11.3, dataset được seed một lần, cùng carrier mock, voucher, cấu hình thuế, 24 lượt warm-up và 100 request đo cho từng kịch bản. Concurrency 1. Bảng so sánh trong cùng lượt; latency tuyệt đối thay đổi giữa các lượt.

| Dòng | API | Baseline P50/P95/P99 (ms) | Bản cuối P50/P95/P99 (ms) | Δ P95 | SQL SELECT/request | Payload bytes |
| ---: | --- | ---: | ---: | ---: | ---: | ---: |
| 1 | Cart | 40.973 / 57.403 / 74.355 | 33.513 / 40.331 / 43.337 | -29.7% | 7 → 9 | 748 → 974 |
| 1 | Preview | 43.241 / 55.142 / 60.011 | 41.540 / 58.605 / 61.747 | 6.3% | 14 → 13 | 579 → 892 |
| 5 | Cart | 35.030 / 43.186 / 46.320 | 32.154 / 46.228 / 51.589 | 7.0% | 11 → 9 | 2684 → 2910 |
| 5 | Preview | 64.462 / 73.543 / 81.617 | 41.523 / 54.940 / 57.269 | -25.3% | 22 → 13 | 899 → 1212 |
| 10 | Cart | 41.506 / 48.850 / 55.782 | 34.931 / 41.534 / 52.011 | -15.0% | 16 → 9 | 5105 → 5323 |
| 10 | Preview | 79.529 / 109.539 / 117.416 | 37.709 / 45.766 / 49.140 | -58.2% | 32 → 13 | 1301 → 1602 |
| 20 | Cart | 54.719 / 69.250 / 75.881 | 27.273 / 32.445 / 37.482 | -53.1% | 26 → 9 | 9954 → 10172 |
| 20 | Preview | 98.862 / 123.440 / 125.380 | 38.741 / 47.591 / 49.480 | -61.4% | 52 → 13 | 2101 → 2402 |
| 50 | Cart | 108.606 / 147.055 / 157.073 | 31.282 / 38.847 / 40.492 | -73.6% | 56 → 9 | 24496 → 24717 |
| 50 | Preview | 196.034 / 262.157 / 324.819 | 41.311 / 54.056 / 55.858 | -79.4% | 112 → 13 | 4501 → 4802 |

**PASS ngưỡng P95 +10% trong lab cho cả 10 kịch bản.** Mức tăng cao nhất là Cart 5 dòng (+7,0%), sau đó Preview 1 dòng (+6,3%). Cart 1 dòng giảm 29,7%. Tổng SELECT ở lượt cuối vẫn là 9 cho Cart và 13 cho Preview theo mọi kích thước. Cả hai bản trả 100/100 HTTP 200 và 0 external API call ở từng kịch bản. Carrier quote trong Preview dùng mock trong tiến trình. Công thức tiền, snapshot và API contract giữ nguyên.

- Backend regression: 126 PASS, 2 bài benchmark opt-in được bỏ qua trong suite. Benchmark riêng chạy thành công. VAT integration kiểm tra fallback, nhiều sản phẩm cùng nhóm 0%, nhóm thiếu mức thuế, mức thuế giao hàng và đọc revision mới ngay sau commit.
- Customer dev: typecheck, lint, build và 62 unit test PASS. Browser với API cục bộ xác minh JWT trên Cart Desktop/Mobile và Checkout voucher hết hạn → HTTP 409 → báo giá mới → khách xác nhận với key mới → HTTP 201.
- Admin Auth: 9/9 HTTP PASS. Carrier/payment sandbox ngoài lab chưa chạy. Kết quả này chỉ phản ánh workload cục bộ nối tiếp, chưa đo dưới tải đồng thời.
- Log: `target/issue34-ab4-original.log`, `target/issue34-ab4-candidate.log`, `target/issue34-post-merge-regression.log`, `target/issue34-post-merge-http.log` và `target/issue34-vat-explain.log`.
