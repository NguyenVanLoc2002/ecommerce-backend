# Issue #34 · Benchmark A/B trên cùng dataset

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

## Kết luận theo ngưỡng P95

- Cart 1 dòng tăng 46,4% (45,572 → 66,712 ms). Preview 1 dòng tăng 14,1% (52,274 → 59,645 ms). Hai trường hợp vượt ngưỡng +10%, nên performance gate chưa đạt.
- Giỏ 50 dòng giảm 67,1% P95 Cart và 81,2% P95 Preview. Cart giữ 10 SELECT và Preview giữ 15 SELECT ở mọi kích thước. Batch inventory loại bỏ mức tăng theo dòng trước đó.
- Ba lượt đọc cấu hình cố định là policy theo khóa chính, bộ gán nhóm thuế theo sản phẩm theo lô, và thuế suất hiệu lực theo nhóm theo lô. Preview dùng chung kết quả hai lượt đọc VAT cho summary và token. Cart 1 dòng tăng đủ ba SELECT. Preview 1 dòng tăng ròng từ 14 lên 15 SELECT sau khi đã tiết kiệm những lượt đọc cũ trong xử lý giỏ. Lượt này đo thời gian cả request, chưa đo riêng từng truy vấn. P99 Preview 10 dòng tăng dù P95 giảm, nên cần thêm lượt đảo thứ tự chạy để lượng hóa độ nhiễu.
- Ưu tiên đánh giá giảm hai lượt đọc VAT xuống một phép join theo tập sản phẩm và nhóm mặc định, đồng thời giữ nhận diện thiếu cấu hình, 0%, không chịu thuế và xung đột thuế suất. Một SELECT cho Free Shipping giữ tính nhất quán tức thời với thay đổi từ Admin. Cache bộ đọc cấu hình cần cơ chế invalidation theo commit và đồng bộ giữa instance. Không dùng cache cho kiểm tra hiệu lực hoặc số lượt voucher cuối cùng, inventory hoặc snapshot tài chính.
- GET Cart chỉ đọc tiến độ, VAT và tồn kho theo lô. Preview chỉ tính và cấp token, không ghi snapshot hay dùng lượt voucher. Create Order giữ kiểm tra tồn kho, redeem voucher và lưu snapshot trong transaction. Payment, Order, refund và invoice tiếp tục dùng dữ liệu đơn đã ghi. Kết quả benchmark chưa đại diện cho sandbox carrier hoặc provider thanh toán.

Log đầy đủ tại `target/issue34-ab2-baseline.log` và `target/issue34-ab2-candidate.log`. Harness dùng `MockPaymentCommerceLifecycleIntegrationTest#benchmarkSharedDataset` với system property `issue34.sharedBenchmark=true`.

## Lượt sau khi đồng bộ dev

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

## Lượt cuối với truy vấn Cart đã gộp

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
