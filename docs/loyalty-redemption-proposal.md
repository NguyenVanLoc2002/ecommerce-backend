# BE #117 — Thiết kế đổi quà Loyalty Đợt 2

**Nghiệp vụ đã duyệt** chính sách, ví dụ và ma trận QC cho Đợt 2. Triển khai trên dev/test sau khi thống nhất hợp đồng ledger với BE #85 và hợp đồng đọc lịch sử với Admin #71.

[BE #117](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/117) · [BE #85](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/85) · [Admin #60](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/60) · [Đợt 2](https://chatgpt.com/g/g-p-6b09525730d48191b44d977fef044154-ecommerce/c/6b101744-8a44-83ec-838b-6e83099bccf5)

## Nền tảng đã duyệt và khoảng trống trên dev

BE #85 quy định `floor(max(0, eligibleNetAmount) / 10000)` điểm tích lũy. Giá trị tính điểm là tiền hàng thực trả sau khi trừ các khoản giảm giá áp vào tiền hàng, gồm voucher và giá trị điểm đã dùng nếu sau này được hỗ trợ. Loại phí vận chuyển và phụ phí. Làm tròn xuống một lần trên tổng đơn. Chỉ ghi nhận khi đơn hoàn tất và thanh toán đủ, với COD có chứng từ đã thu tiền. Dùng phiên bản và snapshot của đơn từ `effectiveAt` theo giờ Việt Nam, giữ số dư cũ và áp dụng về sau. Khi quyết toán đổi/trả hợp lệ, dùng phần tiền hàng còn lại trong snapshot để tính chênh lệch. Phần điểm cần thu hồi vượt số dư được khấu trừ từ điểm tích lũy về sau. [BE #85](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/85)

| Hạng | `qualifyingPoints` |
| --- | ---: |
| BRONZE, mặc định | 0–499 |
| SILVER | 500–1.499 |
| GOLD | 1.500–2.999 |
| DIAMOND | Từ 3.000 |

`availablePoints` là số dư dùng điểm. Dùng hoặc hết hạn điểm khả dụng giữ nguyên điểm xét hạng. Hoàn trả đơn hoặc điều chỉnh hợp lệ có thể hạ hạng. Tỷ lệ 10.000 VND/điểm chỉ áp dụng chiều tích điểm. [BE #85](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/85)

Trên `dev` tại `e62a08e35eda3dcdc25c73db17aba7a7418cd864`, PR #109 đã merge với Flyway V67, API đọc membership, snapshot đơn, tích điểm, thu hồi và cờ đối soát. Cấu hình `app.membership.effective-at` cần mốc kích hoạt chính thức. Sổ hiện có khóa duy nhất `(source_type, source_ref)` và bắt buộc `order_id`, `retained_net_amount`. Hàm ghi hiện dùng một biến điểm kiếm được/thu hồi cho cả số dư và điểm xét hạng. Dùng hàm này để trừ tiền điểm đổi quà sẽ giảm hạng hoặc phát sinh khoản thu hồi sai. Quà ngoài đơn cũng thiếu chứng từ mà schema hiện chấp nhận. API đọc lịch sử phân trang, điều chỉnh có phân quyền và xử lý khoản thiếu căn cứ đối soát vẫn cần phối hợp với #85. [PR #109](https://github.com/NguyenVanLoc2002/ecommerce-backend/pull/109) · [Membership hiện hành](customer-membership.md)

## Chính sách đã duyệt

| Nội dung | Chính sách |
| --- | --- |
| Phạm vi | Đợt 2 đổi một quà vật lý mỗi lượt bằng danh mục Loyalty riêng. Quy đổi điểm thành tiền, voucher bằng điểm, dùng điểm tại checkout và chuyển điểm giữa khách thuộc phạm vi ngoài Đợt 2. Chính sách tích điểm và xếp hạng #85 tiếp tục áp dụng. |
| Danh mục và chi phí | Admin quản lý tên, ảnh, mô tả, điểm nguyên dương, phiên bản, tồn quà, thời gian hiệu lực, hạn mức và trạng thái công bố. Giá được cấu hình và duyệt theo từng quà. Nếu phiên bản thay đổi trước khi chấp nhận, khách phải xác nhận lại. Lưu snapshot chi phí và phiên bản chính sách khi chấp nhận. |
| Điều kiện | Tài khoản Customer đang hoạt động, đủ điểm khả dụng, `recoveryPoints = 0`, chương trình đã công bố và còn hiệu lực, còn suất và còn hạn mức. Mặc định tất cả hạng đủ điều kiện. Hạn mức mặc định là một lượt mỗi khách cho từng quà trong từng chương trình và có thể cấu hình. |
| Ngân sách và giao nhận | Mục tiêu tham khảo là 3% giá trị tiền hàng đủ điều kiện tích điểm, gồm giá vốn quà, đóng gói và giao nhận. Đây là mức tham chiếu lập ngân sách. Shop chịu phí giao trong phạm vi thí điểm được cấu hình. |
| Hủy và lỗi thực hiện | Hoàn 100% debit gốc khi hủy hợp lệ trước bàn giao hoặc shop xác minh không thể thực hiện giao quà. Hủy hợp lệ trước bàn giao khôi phục hạn mức. Chỉ hoàn lại tồn quà khi đã xác minh tình trạng quà. |
| Sau bàn giao | Khách có 14 ngày kể từ khi nhận quà để yêu cầu xử lý quà lỗi, hư hỏng, giao sai hoặc lỗi thực hiện đã xác minh. Hỗ trợ đổi quà hoặc hoàn đủ điểm gốc. Khách đổi ý sau khi nhận quà không thuộc diện hoàn mặc định, trừ trường hợp chính sách hoặc pháp luật áp dụng yêu cầu khác. Hoàn sau bàn giao không tự động khôi phục hạn mức. Nhập lại tồn cần xác minh tình trạng quà. |
| Hiệu lực và theo dõi | Đợt 2 chưa áp dụng hết hạn điểm khả dụng. Chương trình kết thúc vẫn tiếp tục xử lý các lượt đã `ACCEPTED`. Mục tiêu xử lý là 3 ngày làm việc. Sau 7 ngày chưa xử lý xong, đánh dấu để Admin kiểm tra và chỉ hoàn khi đã xác minh giao nhận hoặc lỗi thực hiện. |
| Số dư và thu hồi | Một debit và tối đa một bút toán đảo trên mỗi lượt. Chỉ thay đổi `availablePoints`. Nếu phát sinh khoản chờ thu hồi giữa debit và hoàn, vẫn hoàn theo debit gốc và giữ nguyên `recoveryPoints`. Chặn lượt mới đến khi cơ chế thu hồi #85 xử lý xong. Quà đổi không tạo điểm tích lũy hay đơn hàng mua sắm. |
| Thẩm quyền | Tách quyền quản lý danh mục, công bố chương trình, xử lý giao quà, hủy/hoàn và điều chỉnh điểm thủ công. Hoàn ngoại lệ và điều chỉnh thủ công cần quyền phê duyệt riêng. Audit gồm actor, lý do, chứng từ, thời điểm, số dư trước/sau và `redemptionId` đối với thao tác liên quan lượt đổi. |

## Hợp đồng giao dịch

**Trạng thái và thời điểm ghi điểm**

| Chuyển trạng thái | Điều kiện và tác động |
| --- | --- |
| Tạo → `ACCEPTED` | Backend xác thực và kiểm tra điều kiện. Ghi lượt đổi, giữ suất và ghi debit trong cùng transaction MariaDB. Lỗi kiểm tra hoặc rollback giữ nguyên điểm và suất. |
| `ACCEPTED` → `FULFILLED` | Xác nhận bàn giao bằng chứng từ, chốt suất. Debit đã được ghi khi chấp nhận. |
| `ACCEPTED` → `CANCELLED` | Xác minh chưa bàn giao hoặc shop không thể giao. Hủy, ghi bút toán hoàn, khôi phục hạn mức của hủy hợp lệ trước bàn giao và nhả suất đã xác minh còn khả dụng trong cùng transaction. |
| `FULFILLED` → `REFUNDED` | Xử lý yêu cầu đủ điều kiện và đúng hạn theo chứng từ. Ghi hoàn 100% debit gốc và cập nhật trạng thái trong cùng transaction. Hạn mức giữ nguyên. |

Nếu xử lý bằng đổi quà, theo dõi chứng từ và lần giao thay thế dưới cùng `redemptionId`. Chi tiết trạng thái nghiệp vụ, xử lý tồn đổi quà và khóa chống xử lý đồng thời với hoàn điểm phải được chốt trong hợp đồng Backend. Đổi quà không tạo debit mới, không cộng điểm tích lũy và không tạo Order mua sắm. Mốc tính 14 ngày dựa trên thời điểm nhận quà đã xác minh. Backend cần công bố quy ước biên thời gian và lịch ngày làm việc cho kiểm thử thống nhất.

`CANCELLED` và `REFUNDED` là trạng thái kết thúc. Bàn giao chưa rõ kết quả cần đối soát theo chứng từ nguồn trước khi quyết định tiếp. Nếu khâu giao nhận ở ngoài transaction, ghi sự kiện phát việc bền vững cùng trạng thái, xử lý bên ngoài bằng khóa theo lượt đổi và đối soát kết quả không rõ trước khi lặp hoặc hoàn điểm. Trạng thái nội bộ đang bàn giao phải ngăn hủy tự động cho đến khi có kết quả cuối. Mốc 7 ngày chỉ tạo dấu hiệu cần kiểm tra.

**Định danh, sổ điểm và chứng từ**

- Backend sinh `redemptionId` bất biến, đề xuất UUID. Bản ghi giữ `customerId`, `rewardId`, phiên bản, chi phí snapshot, trạng thái và thời điểm UTC. Chứng từ bàn giao, hủy hoặc trả có loại, định danh nguồn, actor, lý do và thời điểm xác minh. Lượt đổi vật lý Đợt 2 sử dụng chứng từ Loyalty và giao nhận riêng.
- Dùng cùng sổ và tài khoản #85. Mở rộng liên kết `redemptionId` và ràng buộc nguồn theo loại. Dòng nghiệp vụ đơn giữ FK `order_id` và dữ kiện tiền hàng. Dòng đổi quà bắt buộc có FK lượt đổi và có thể bỏ trống hai trường thuộc riêng đơn hàng. Chốt migration cùng owner #85, dùng migration mới và giữ lịch sử V67. Khi bổ sung đọc số dư sau giao dịch, các dòng cũ thiếu snapshot cần hiển thị theo khả năng đối soát, không gán số dư hiện tại cho dòng lịch sử.
- `REDEMPTION_DEBIT` dùng `redemptionId` làm khóa nguồn. `REDEMPTION_REVERSAL` dùng cùng ID với loại nguồn khác cho cả hủy và hoàn, đồng thời liên kết bút toán debit gốc và chứng từ đã xác minh. Ràng buộc duy nhất theo cặp loại/ID bảo đảm một debit và tối đa một lần đảo, kể cả khi hai yêu cầu có khóa HTTP hoặc chứng từ khác nhau. Số hoàn lấy từ debit gốc. Debit và bút toán đảo chỉ đổi `availablePoints`. Các bút toán này giữ nguyên `qualifyingPoints`, hạng và khoản chờ thu hồi.
- Ghi delta, số dư sau ghi, phiên bản, nguồn, actor, lý do, chứng từ, thời điểm và số dư trước ghi. Đối soát bằng số dư đầu kỳ đã xác minh cộng các delta theo tài khoản. Tài khoản số dư legacy cần có mốc mở sổ. Thiếu căn cứ thì đánh dấu để đối soát. Số dư hiện tại và ledger thay đổi cùng transaction.

**Retry, concurrency và phân quyền**

- Mỗi lệnh khách/nhân viên cần `Idempotency-Key` theo quy ước hiện có, tối đa 100 ký tự. Lưu theo khách hoặc actor đã xác thực + loại lệnh + khóa, kèm hash payload chuẩn hóa gồm đối tượng và phiên bản khi có. Lệnh đã chốt và cùng hash trả kết quả gốc, cùng `redemptionId`. Đọc chi tiết để lấy trạng thái/số dư mới nhất. Khác hash trả `409 IDEMPOTENCY_KEY_CONFLICT`. Lệnh cùng khóa đang xử lý có thể trả `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. Timeout thử lại cùng khóa. Lỗi nghiệp vụ đã chốt được phát lại cùng kết quả. Khi khách muốn thử lại sau khi nạp thêm điểm, tạo lệnh và khóa mới. Lỗi hạ tầng rollback cho phép retry cùng khóa. Ràng buộc khóa của lệnh và kết quả thành công phải bền vững cùng transaction có side effect.
- Serialize cập nhật cùng khách bằng khóa bi quan tài khoản Loyalty của Customer. Dùng khóa hoặc cập nhật có điều kiện cho trạng thái lượt đổi và suất quà, kiểm tra lại điều kiện trong transaction. Các lệnh đổi đi theo thứ tự khóa tài khoản → lượt đổi hiện hữu → suất quà. Luồng hiện tại của #85 có thể khóa đơn trước tài khoản. Nếu mở rộng sang đơn, thống nhất thứ tự chung trước khi tích hợp và tránh đường tài khoản → đơn. Retry deadlock/lock timeout có giới hạn, bắt đầu transaction mới với cùng khóa. Ràng buộc DB chống tạo trùng khi chạy nhiều instance.
- Lấy danh tính từ phiên đăng nhập, kiểm tra quyền và quyền sở hữu ở mỗi lệnh/đọc trước khi trả cả kết quả replay. ID của người khác trả 404 cho Customer. Thiếu xác thực trả 401, thiếu quyền nhân viên trả 403. Server lấy giá từ snapshot đã xác nhận, kiểm tra chứng từ và tính số điểm. Giới hạn dữ liệu cá nhân trong audit và response.

**Tác động và module**

Đề xuất API bổ sung trên `/api/v1` với `ApiResponse`/`ErrorResponse`. Lệnh tạo nhận `rewardId` và phiên bản đã xác nhận, trả `redemptionId`, trạng thái, chi phí và số dư tại thời điểm ghi. Giá/hạn mức/số dư thay đổi trả mã lỗi miền theo quy ước chung. Giữ các hợp đồng đọc membership và trường/bộ lọc `loyaltyPoints` với nghĩa điểm khả dụng. Chốt route, DTO, mã lỗi và ma trận quyền trước khi tích hợp frontend. RBAC trên dev có phân cấp `SUPER_ADMIN > ADMIN > STAFF > CUSTOMER` và chốt quyền tại endpoint/use case. Cần đối chiếu quyền hiệu lực của CSKH, kho và quản lý. Mỗi thao tác Loyalty cần kiểm tra quyền riêng ở server, kể cả duyệt ngoại lệ và replay. Phân công quyền cụ thể thuộc hợp đồng triển khai.

Customer sở hữu số dư, ledger và use case đổi. Luồng điều phối sử dụng hợp đồng của module quản lý suất hoặc chứng từ nếu cần, theo chiều phụ thuộc đã kiểm tra. Repository chịu trách nhiệm câu SQL, khóa và truy vấn. Dùng projection phân trang và chỉ mục theo khách, thời gian, ID và nguồn để tránh N+1. Giữ transaction ngắn. Mở rộng bằng migration Flyway mới, giữ nguyên V67. Bảo toàn KPI #114 và các hợp đồng thanh toán, voucher, checkout, đổi trả đơn hàng. Admin #71 cần thống nhất DTO lịch sử gồm delta, số dư sau, `redemptionId`, loại/mã chứng từ và liên kết đơn/quà nếu có. Customer Web lấy chi phí, trạng thái và số dư từ server. [Kiến trúc module](modular-architecture.md) · [API hiện hành](api-common.md) · [Admin #71](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/71)

## Ví dụ đã duyệt và ma trận QC triển khai

Dữ liệu giả định: khách có 120 điểm khả dụng, 600 điểm xét hạng, khoản chờ thu hồi bằng 0 và một quà mẫu giá 80 điểm. Mỗi dòng thử độc lập trừ khi ghi rõ giao dịch trước đó. Con số 80 chỉ phục vụ kiểm tra.

| Ca | Kết quả kỳ vọng |
| --- | --- |
| Đổi thành công | Sinh một ID, giữ một suất, ghi một debit −80. Số dư 40, vẫn 600 điểm xét hạng và SILVER. Bàn giao không ghi thêm debit. |
| Thiếu điểm | Bắt đầu với 79 điểm. Yêu cầu 80 điểm bị từ chối, còn 79, số suất giữ nguyên và không có debit. |
| Gửi lại sau timeout | Retry cùng khóa và payload sau commit trả ID và kết quả gốc. Cùng khóa khác quà/phiên bản trả 409. Chỉ còn một debit và một suất đã giữ. |
| Hủy trước bàn giao | Sau debit, xác minh quà chưa bàn giao. Trạng thái `CANCELLED`, ghi +80 và nhả suất sau khi xác minh quà khả dụng. Khôi phục hạn mức. Số dư về 120. Lặp hủy hoặc gửi hoàn lần nữa không cộng thêm. |
| Hoàn sau bàn giao | Sau debit và bàn giao, có chứng từ trả đủ điều kiện. Nếu giá quà đã đổi thành 100, vẫn hoàn +80. Trạng thái `REFUNDED`, số dư 120. Hạn mức giữ nguyên. Thiếu căn cứ, quá hạn hoặc khách đổi ý không thuộc ngoại lệ thì giữ trạng thái và số dư 40. |
| Hai lượt đồng thời | Dùng hai khóa khác nhau, còn hai suất và 120 điểm. Dùng hai quà cùng giá hoặc cấu hình hạn mức tối thiểu hai lượt để ca này chỉ kiểm tra số dư. Một lượt thành công, lượt còn lại thiếu điểm. Số dư 40, một debit. Với hai khách đủ điểm tranh suất cuối, một lượt thành công và khách còn lại giữ đủ điểm. |
| Hủy tranh với bàn giao hoặc hoàn lặp | Chỉ một transition hợp lệ thắng. Nếu bàn giao thắng, hủy bị từ chối, hoàn tiếp theo cần chứng từ. Hai khóa hoặc hai chứng từ gửi hoàn cho cùng lượt chỉ ghi một bút toán đảo. |
| Khoản thu hồi phát sinh xen giữa | Ví dụ còn 40 sau debit, quyết toán đơn thu hồi 70 điểm, tiêu hết 40 và tạo khoản chờ thu hồi 30. Hoàn đổi quà hợp lệ khôi phục 80 khả dụng, khoản chờ thu hồi vẫn là 30. Lượt đổi mới bị chặn. |
| Rollback và phân quyền | Lỗi trước commit sau khi thử giữ suất giữ nguyên cả suất, ledger, điểm và trạng thái. Khách khác không đọc/hủy/replay được. Nhân viên thiếu quyền không thể hoàn hoặc điều chỉnh. |
| Shop không thể giao hoặc trạng thái chưa rõ | Đã xác minh shop không thể giao thì hoàn toàn bộ debit gốc một lần. Sau 7 ngày chưa xử lý xong, lượt cần Admin kiểm tra. Trạng thái giao chưa rõ giữ nguyên số dư. |
| Yêu cầu đổi quà sau bàn giao | Quà hư hỏng có chứng từ, yêu cầu trong 14 ngày. Nếu được duyệt đổi, theo dõi lần giao thay thế cùng lượt, giữ số dư 40 và giữ hạn mức đã dùng. |
| Kết thúc chương trình và vùng giao | Chặn lượt mới khi hết hiệu lực hoặc ngoài vùng thí điểm. Lượt đã `ACCEPTED` tiếp tục xử lý. Khách trong vùng thí điểm được shop chịu phí giao quà. |

Nghiệm thu triển khai bằng API thật với MariaDB và giao dịch riêng chạy đồng thời. Kiểm thêm mốc hiệu lực/giá mới, lỗi kết nối sau commit, phục hồi sau khi dừng tiến trình, race với tích/thu hồi điểm, migration dữ liệu cũ, query count của lịch sử và tương thích API hồ sơ. Không dùng kết quả CI nền để suy ra các ca này đã chạy.

| Acceptance Criterion thiết kế | Trạng thái |
| --- | --- |
| Phạm vi, chi phí, điều kiện, hủy/hoàn, hạn và thẩm quyền | Đã được nghiệp vụ duyệt cho Đợt 2. |
| Hợp đồng ID, ledger, chứng từ, số dư, trạng thái, retry và concurrency | Đã bàn giao thiết kế. Thống nhất chi tiết schema và hợp đồng API trong các ticket triển khai. |
| Ví dụ thành công, thiếu điểm, gửi lại, hủy và hoàn | Đã được nghiệp vụ duyệt cùng ma trận QC. Chờ nghiệm thu triển khai bằng API thật. |

## Trình tự triển khai

1. [Backend #132](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/132) phối hợp #85 về ledger ngoài đơn và Admin #71 về DTO lịch sử. Công bố hợp đồng API, quyền, trạng thái và quy tắc giao nhận cho frontend.
2. [Admin Web #81](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/81) và [Customer Web #85](https://github.com/NguyenVanLoc2002/ecommerce-customer-web/issues/85) triển khai song song sau khi có hợp đồng. Tích hợp trên dev/test khi Backend có API thật.
3. [Integration Testing #133](https://github.com/NguyenVanLoc2002/ecommerce-backend/issues/133) chuẩn bị fixture song song và nghiệm thu sau khi cả ba bản trên dev/test sẵn sàng. Ghi SHA, bằng chứng MariaDB, giao dịch đồng thời, audit và hồi quy. Theo dõi kết quả tại Admin #60.
