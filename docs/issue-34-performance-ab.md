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
