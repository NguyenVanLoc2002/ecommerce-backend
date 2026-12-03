# BE #117 — Đề xuất đổi quà Loyalty cho Đợt 2

**Trạng thái đề xuất.** Cần nghiệp vụ phê duyệt chính sách và các ví dụ bên dưới. Thiết kế độc lập. Triển khai và nghiệm thu trên dev/test sau khi duyệt và khi các hợp đồng ledger cần dùng của BE #85 đã sẵn sàng.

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

## Chính sách đề nghị duyệt

| Quyết định | Phương án đề xuất để duyệt |
| --- | --- |
| Quà và điều kiện | Thí điểm một quà vật lý mỗi lượt, từ danh mục riêng có hiệu lực và hạn mức do nghiệp vụ duyệt. Tài khoản Customer đang hoạt động, đủ điểm khả dụng, danh mục còn hiệu lực, còn suất và còn trong hạn mức áp dụng. Nghiệp vụ chọn danh sách quà, số suất, hạn mức từng khách, cách nhận và chi phí nhận quà nếu có. Voucher, dùng điểm tại checkout, quy đổi ra tiền và quyền lợi riêng theo hạng cần quyết định riêng. |
| Chi phí điểm | Giá nguyên dương theo từng quà và phiên bản do Backend quản lý, lấy từ danh mục đã duyệt. Khách xác nhận phiên bản đã thấy. Giá đổi sau đó yêu cầu xác nhận lại. Khi chấp nhận, lưu snapshot chi phí, phiên bản và điều kiện áp dụng. Giá mới chỉ áp cho lượt mới. |
| Hủy trước bàn giao | Chủ lượt đổi được yêu cầu hủy trước khi bàn giao. Nếu xác nhận chưa bàn giao, hủy và hoàn đủ số điểm theo snapshot, đồng thời nhả suất khi có xác nhận quà vẫn khả dụng. Nếu đang đối soát bàn giao, giữ nguyên trạng thái và số dư đến khi có kết quả xác minh. |
| Hoàn sau bàn giao | Nhân viên được cấp quyền chỉ xác nhận hoàn sau khi có chứng từ quà đã trả hợp lệ hoặc lỗi thực hiện từ hệ thống đã được xác minh. Hoàn đủ điểm theo snapshot cho một quà. Việc nhập lại suất cần xác nhận tình trạng quà. Lý do đủ điều kiện, thời hạn trả, loại chứng từ và ngoại lệ do nghiệp vụ duyệt. |
| Hết hạn | Đề nghị chưa áp hạn điểm khả dụng. Thời hạn mở danh mục kiểm tra khi chấp nhận lượt mới. Nếu áp hạn nhận quà, nghiệp vụ duyệt thời điểm và hậu quả. Đề nghị yêu cầu đã hết hạn và xác minh chưa bàn giao đi qua cùng cơ chế hủy/hoàn một lần. Hạn điểm theo lô hoặc hạn voucher cần thiết kế riêng. |
| Khoản chờ thu hồi của #85 | Đề nghị tạm chặn lượt đổi mới khi còn `recoveryPoints`. Hoàn đổi quà khôi phục số điểm đã trừ vào `availablePoints`, giữ riêng khoản chờ thu hồi. Điểm tích lũy về sau xử lý khoản chờ thu hồi theo #85. Nghiệp vụ cần duyệt cách xử lý khi hai số dư cùng dương. |
| Thẩm quyền | Khách đọc và yêu cầu hủy lượt của mình. Quyền công bố danh mục, xử lý fulfill/hủy/hoàn và điều chỉnh thủ công cần được cấp riêng ở server. Hoàn ngoại lệ hoặc điều chỉnh thủ công cần lý do, chứng từ, actor, thời điểm và số dư trước/sau. Nghiệp vụ duyệt vai trò, hạn mức và khi nào cần người duyệt thứ hai. Điều chỉnh thủ công đi theo hợp đồng riêng của #85. |

## Hợp đồng giao dịch đề xuất

**Trạng thái và thời điểm ghi điểm**

| Chuyển trạng thái | Điều kiện và tác động |
| --- | --- |
| Tạo → `ACCEPTED` | Backend xác thực và kiểm tra điều kiện. Ghi lượt đổi, giữ suất và ghi debit trong cùng transaction MariaDB. Lỗi kiểm tra hoặc rollback giữ nguyên điểm và suất. |
| `ACCEPTED` → `FULFILLED` | Xác nhận bàn giao bằng chứng từ, chốt suất. Debit đã được ghi khi chấp nhận. |
| `ACCEPTED` → `CANCELLED` | Xác minh chưa bàn giao. Hủy, ghi bút toán hoàn theo debit gốc và nhả suất khả dụng trong cùng transaction. |
| `FULFILLED` → `REFUNDED` | Duyệt chứng từ hoàn sau bàn giao. Ghi bút toán hoàn theo debit gốc và cập nhật trạng thái trong cùng transaction. |

`CANCELLED` và `REFUNDED` là trạng thái kết thúc. Bàn giao chưa rõ kết quả cần đối soát theo chứng từ nguồn trước khi quyết định tiếp. Nếu khâu giao nhận ở ngoài transaction, ghi sự kiện phát việc bền vững cùng trạng thái, xử lý bên ngoài bằng khóa theo lượt đổi và đối soát kết quả không rõ trước khi lặp hoặc hoàn điểm. Trạng thái nội bộ đang bàn giao phải ngăn hủy tự động cho đến khi có kết quả cuối.

**Định danh, sổ điểm và chứng từ**

- Backend sinh `redemptionId` bất biến, đề xuất UUID. Bản ghi giữ `customerId`, `rewardId`, phiên bản, chi phí snapshot, trạng thái và thời điểm UTC. Chứng từ bàn giao, hủy hoặc trả có loại, định danh nguồn, actor, lý do và thời điểm xác minh. Liên kết đơn thật khi có.
- Dùng cùng sổ và tài khoản #85. Đề xuất bổ sung liên kết `redemptionId` và ràng buộc nguồn theo loại. Dòng nghiệp vụ đơn giữ FK `order_id` và dữ kiện tiền hàng. Dòng đổi quà bắt buộc có FK lượt đổi và có thể bỏ trống hai trường thuộc riêng đơn hàng. Chốt migration sau khi owner #85 duyệt, dùng migration mới và giữ lịch sử V67. Khi bổ sung đọc số dư sau giao dịch, các dòng cũ thiếu snapshot cần hiển thị theo khả năng đối soát, không gán số dư hiện tại cho dòng lịch sử.
- `REDEMPTION_DEBIT` dùng `redemptionId` làm khóa nguồn. `REDEMPTION_REVERSAL` dùng cùng ID với loại nguồn khác cho cả hủy và hoàn, đồng thời liên kết bút toán debit gốc và chứng từ đã xác minh. Ràng buộc duy nhất theo cặp loại/ID bảo đảm một debit và tối đa một lần đảo, kể cả khi hai yêu cầu có khóa HTTP hoặc chứng từ khác nhau. Số hoàn lấy từ debit gốc. Debit và bút toán đảo chỉ đổi `availablePoints`. Phương án đề xuất giữ nguyên `qualifyingPoints`, hạng và khoản chờ thu hồi.
- Ghi delta, số dư sau ghi, phiên bản, nguồn, actor và thời điểm. Đối soát bằng số dư đầu kỳ đã xác minh cộng các delta theo tài khoản. Tài khoản số dư legacy cần có mốc mở sổ; thiếu căn cứ thì đánh dấu để đối soát. Số dư hiện tại và ledger thay đổi cùng transaction.

**Retry, concurrency và phân quyền**

- Mỗi lệnh khách/nhân viên cần `Idempotency-Key` theo quy ước hiện có, tối đa 100 ký tự. Lưu theo khách hoặc actor đã xác thực + loại lệnh + khóa, kèm hash payload chuẩn hóa gồm đối tượng và phiên bản khi có. Lệnh đã chốt và cùng hash trả kết quả gốc, cùng `redemptionId`. Đọc chi tiết để lấy trạng thái/số dư mới nhất. Khác hash trả `409 IDEMPOTENCY_KEY_CONFLICT`. Lệnh cùng khóa đang xử lý có thể trả `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. Timeout thử lại cùng khóa. Lỗi nghiệp vụ đã chốt được phát lại cùng kết quả. Khi khách muốn thử lại sau khi nạp thêm điểm, tạo lệnh và khóa mới. Lỗi hạ tầng rollback cho phép retry cùng khóa. Ràng buộc khóa của lệnh và kết quả thành công phải bền vững cùng transaction có side effect.
- Serialize cập nhật cùng khách bằng khóa bi quan tài khoản Loyalty của Customer. Dùng khóa hoặc cập nhật có điều kiện cho trạng thái lượt đổi và suất quà, kiểm tra lại điều kiện trong transaction. Các lệnh đổi đi theo thứ tự khóa tài khoản → lượt đổi hiện hữu → suất quà. Luồng hiện tại của #85 có thể khóa đơn trước tài khoản. Nếu mở rộng sang đơn, thống nhất thứ tự chung trước khi tích hợp và tránh đường tài khoản → đơn. Retry deadlock/lock timeout có giới hạn, bắt đầu transaction mới với cùng khóa. Ràng buộc DB chống tạo trùng khi chạy nhiều instance.
- Lấy danh tính từ phiên đăng nhập, kiểm tra quyền và quyền sở hữu ở mỗi lệnh/đọc trước khi trả cả kết quả replay. ID của người khác trả 404 cho Customer. Thiếu xác thực trả 401, thiếu quyền nhân viên trả 403. Server lấy giá từ snapshot đã xác nhận, kiểm tra chứng từ và tính số điểm. Giới hạn dữ liệu cá nhân trong audit và response.

**Tác động và module**

Đề xuất API bổ sung trên `/api/v1` với `ApiResponse`/`ErrorResponse`. Lệnh tạo nhận `rewardId` và phiên bản đã xác nhận, trả `redemptionId`, trạng thái, chi phí và số dư tại thời điểm ghi. Giá/hạn mức/số dư thay đổi trả mã lỗi miền theo quy ước chung. Giữ các hợp đồng đọc membership và trường/bộ lọc `loyaltyPoints` với nghĩa điểm khả dụng. Chi tiết API và phân quyền cụ thể cần thống nhất với owner khi có quyết định nghiệp vụ.

Customer sở hữu số dư, ledger và use case đổi. Luồng điều phối sử dụng hợp đồng của module quản lý suất hoặc chứng từ nếu cần, theo chiều phụ thuộc đã kiểm tra. Repository chịu trách nhiệm câu SQL, khóa và truy vấn. Dùng projection phân trang và chỉ mục theo khách, thời gian, ID và nguồn để tránh N+1. Giữ transaction ngắn. Admin #71 cần thống nhất DTO lịch sử gồm delta, số dư sau, `redemptionId`, loại/mã chứng từ và liên kết đơn/quà nếu có. Customer Web lấy chi phí, trạng thái và số dư từ server. [Kiến trúc module](modular-architecture.md) · [API hiện hành](api-common.md) · [Admin #71](https://github.com/NguyenVanLoc2002/ecommerce-admin-web/issues/71)

## Ví dụ để duyệt và ma trận QC triển khai

Dữ liệu giả định: khách có 120 điểm khả dụng, 600 điểm xét hạng, khoản chờ thu hồi bằng 0 và một quà mẫu giá 80 điểm. Mỗi dòng thử độc lập trừ khi ghi rõ giao dịch trước đó. Con số 80 chỉ phục vụ kiểm tra.

| Ca | Kết quả kỳ vọng |
| --- | --- |
| Đổi thành công | Sinh một ID, giữ một suất, ghi một debit −80. Số dư 40, vẫn 600 điểm xét hạng và SILVER. Bàn giao không ghi thêm debit. |
| Thiếu điểm | Bắt đầu với 79 điểm. Yêu cầu 80 điểm bị từ chối, còn 79, số suất giữ nguyên và không có debit. |
| Gửi lại sau timeout | Retry cùng khóa và payload sau commit trả ID và kết quả gốc. Cùng khóa khác quà/phiên bản trả 409. Chỉ còn một debit và một suất đã giữ. |
| Hủy trước bàn giao | Sau debit, xác minh quà chưa bàn giao. Trạng thái `CANCELLED`, ghi +80 và nhả suất khả dụng. Số dư về 120. Lặp hủy hoặc gửi hoàn lần nữa không cộng thêm. |
| Hoàn sau bàn giao | Sau debit và bàn giao, có chứng từ trả đủ điều kiện. Nếu giá quà đã đổi thành 100, vẫn hoàn +80. Trạng thái `REFUNDED`, số dư 120. Không có chứng từ thì giữ trạng thái và số dư 40. |
| Hai lượt đồng thời | Dùng hai khóa khác nhau, còn hai suất và 120 điểm. Một lượt thành công, lượt còn lại thiếu điểm. Số dư 40, một debit. Với hai khách đủ điểm tranh suất cuối, một lượt thành công và khách còn lại giữ đủ điểm. |
| Hủy tranh với bàn giao hoặc hoàn lặp | Chỉ một transition hợp lệ thắng. Nếu bàn giao thắng, hủy bị từ chối, hoàn tiếp theo cần chứng từ. Hai khóa hoặc hai chứng từ gửi hoàn cho cùng lượt chỉ ghi một bút toán đảo. |
| Khoản thu hồi phát sinh xen giữa | Ví dụ còn 40 sau debit, quyết toán đơn thu hồi 70 điểm, tiêu hết 40 và tạo khoản chờ thu hồi 30. Hoàn đổi quà hợp lệ khôi phục 80 khả dụng, khoản chờ thu hồi vẫn là 30. Lượt đổi mới bị chặn theo phương án đề nghị. |
| Rollback và phân quyền | Lỗi trước commit sau khi thử giữ suất giữ nguyên cả suất, ledger, điểm và trạng thái. Khách khác không đọc/hủy/replay được. Nhân viên thiếu quyền không thể hoàn hoặc điều chỉnh. |

Nghiệm thu triển khai bằng API thật với MariaDB và giao dịch riêng chạy đồng thời. Kiểm thêm mốc hiệu lực/giá mới, lỗi kết nối sau commit, phục hồi sau khi dừng tiến trình, race với tích/thu hồi điểm, migration dữ liệu cũ, query count của lịch sử và tương thích API hồ sơ. Không dùng kết quả CI nền để suy ra các ca này đã chạy.

| Acceptance Criterion | Trạng thái |
| --- | --- |
| Chốt phạm vi, chi phí, điều kiện, hủy/hoàn, hạn và thẩm quyền | Có đề xuất và căn cứ #85. Chưa đạt điều kiện chốt vì chờ duyệt các quyết định trong bảng chính sách. |
| Bàn giao liên kết ID, ledger, nguồn, số dư, trạng thái và xử lý retry/concurrency | Đã mô tả hợp đồng thiết kế để review. Triển khai cần có hợp đồng ledger mở rộng của #85 và kiểm thử MariaDB. |
| Nghiệp vụ duyệt ví dụ thành công, thiếu điểm, gửi lại, hủy và hoàn | Đã có ví dụ và kết quả kỳ vọng. Chưa đạt điều kiện phê duyệt. |
