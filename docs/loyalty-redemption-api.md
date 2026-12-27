# Loyalty Redemption API · BE #132

Hợp đồng bổ sung cho [thiết kế đã duyệt](loyalty-redemption-proposal.md), [OpenAPI](loyalty-redemption-openapi.yaml) và [Membership](customer-membership.md). API dưới `/api/v1` dùng Bearer access token, `ApiResponse`, `ErrorResponse` và `PagedResponse`. Giai đoạn thí điểm chạy trên dev/test.

## Danh mục và đổi quà

- Customer đọc quà theo chương trình tại `/loyalty/rewards`. Một quà vật lý mỗi lượt. Client gửi `rewardId`, `rewardVersion` và `addressId` của chính mình. Quà chỉ hiển thị khi đã công bố và đang có hiệu lực. Giá và phiên bản đến từ server. Vùng thí điểm dùng mã tỉnh trong danh mục địa chỉ, địa chỉ giao phải có mã tỉnh và xã đã chuẩn hóa. Shop chịu phí. Mọi hạng đều có thể đổi.
- Admin quản lý chương trình, định danh phiên bản giá và cấu hình quà, tồn khả dụng và hạn mức mỗi khách/quà/chương trình. Mặc định hạn mức 1. Lệnh cập nhật và công bố gửi phiên bản hiện tại để phát hiện cập nhật đồng thời. Giá hoặc cấu hình quà thay đổi yêu cầu Customer xác nhận lại. Biến động tồn tăng phiên bản Admin, nhưng Customer vẫn có thể dùng phiên bản đã xác nhận từ khi cấu hình hiện tại có hiệu lực. Tồn nhập trong hợp đồng là tồn khả dụng, độc lập với suất đã giữ. Mục tiêu ngân sách 3% dùng để tham khảo.
- Thời gian API dùng ISO 8601 có offset. Backend lưu UTC, hiệu lực chương trình theo khoảng `[startsAt, endsAt)`. Mục tiêu bàn giao tính đến cùng giờ địa phương sau ba ngày làm việc tại Asia/Ho_Chi_Minh, từ thứ Hai đến thứ Sáu. Đợt thí điểm dùng lịch này, gồm cả ngày lễ rơi vào ngày làm việc. Cờ `reviewRequired` bật từ 7 × 24 giờ kể từ khi chấp nhận nếu đang chờ xử lý. Cờ chỉ phục vụ kiểm tra.

## Trạng thái và chứng từ

| Thao tác | Điều kiện và kết quả |
| --- | --- |
| Chấp nhận | Tài khoản hoạt động, vùng hợp lệ, phiên bản đúng, đủ điểm, recovery bằng 0, còn tồn và quota. Ghi `ACCEPTED`, giữ tồn và ghi debit trong cùng giao dịch. |
| Bắt đầu bàn giao | `ACCEPTED → HANDOVER_PENDING`. Dùng khi tiến hành bàn giao bên ngoài. Lượt chưa rõ kết quả cần đối soát. |
| Bàn giao | `ACCEPTED/HANDOVER_PENDING → FULFILLED` với chứng từ và giờ nhận đã xác minh. |
| Hủy | `ACCEPTED → CANCELLED` trước bàn giao. `HANDOVER_PENDING` chỉ cho phép nhân viên hủy khi có chứng từ xác minh giao thất bại. Hoàn đủ điểm, trả quota và chỉ nhập lại tồn có xác minh. |
| Yêu cầu sau giao | `FULFILLED → CLAIM_REQUESTED` khi lý do thuộc diện quà lỗi, hư hỏng, giao sai hoặc lỗi thực hiện. Mốc tính từ lúc nhận đã xác minh đến hết thời điểm cộng đúng 14 ngày ở Việt Nam. |
| Hoàn | `CLAIM_REQUESTED → REFUNDED` sau xác minh chứng từ. Hoàn theo debit gốc, giữ quota và chỉ nhập lại tồn đã xác minh. Hoàn ngoại lệ từ `FULFILLED` cần quyền phê duyệt riêng và lý do căn cứ. |
| Đổi hoặc từ chối yêu cầu | `CLAIM_REQUESTED → REPLACEMENT_PENDING` giữ một suất thay thế của cùng quà. Xác minh bàn giao thay thế đưa về `FULFILLED` với mốc nhận mới. Có thể từ chối yêu cầu về `FULFILLED` bằng chứng từ. Một lượt dùng cùng redemptionId và một debit. Nếu shop xác minh không thể giao thay thế, dùng `REPLACEMENT_UNABLE` để hoàn điểm, giữ quota và xác minh tồn riêng. |
| Xác minh tồn sau xử lý | Kho có thể dùng `CONFIRM_RESTOCK` kèm chứng từ cho lượt kết thúc còn `restockPending: true`. Hành động nhập lại tối đa một suất và giữ trạng thái, quota và điểm. |

`CANCELLED` và `REFUNDED` kết thúc lượt. Lượt đã chấp nhận tiếp tục xử lý khi chương trình hết hiệu lực. Tác vụ ngoài ứng dụng chỉ thực hiện sau khi trạng thái chờ đã được ghi bền vững. Trạng thái, mã chứng từ, actor, lý do, thời gian và số dư được ghi audit. Chứng từ là mã tham chiếu tới nguồn đã xác minh. Tránh đưa thông tin cá nhân vào trường lý do hoặc mã chứng từ. Địa chỉ giao lấy từ snapshot và chỉ hiện trong chi tiết dành cho nhân viên được cấp quyền. Customer đọc các mốc và số dư của mình. Đợt thí điểm dùng xác nhận thủ công trong API, kho bắt đầu bàn giao bằng `BEGIN_HANDOVER` trước khi giao bên ngoài.

## Ledger và lịch sử

BE #85 sở hữu tài khoản điểm và ledger duy nhất. Use case đổi quà sở hữu transaction và khóa theo thứ tự tài khoản → lượt đã tồn tại → chương trình/quà. `REDEMPTION_DEBIT` và `REDEMPTION_REVERSAL` dùng `redemptionId` làm `sourceRef`. Khoá duy nhất `(source_type, source_ref)` bảo vệ một debit và tối đa một reversal. Reversal liên kết debit gốc. Cả hai ghi số dư trước/sau và giữ nguyên các điểm xét hạng, hạng và khoản chờ thu hồi. Lượt mới bị chặn nếu recovery dương, kể cả sau khi một lượt cũ được hoàn. V73 mở rộng V67. V70 thuộc PR #136 đã merge. V71 và V72 lần lượt thuộc PR #137 và #134, cần điều phối thứ tự áp dụng trên cùng schema. Luồng đổi không tạo Order.

Admin #71 và #81 dùng cùng `GET /admin/customers/{customerId}/membership/ledger`. Customer đọc lịch sử của mình tại `GET /loyalty/ledger`. Trang gốc 0, mặc định 20, tối đa 100, sắp theo `occurredAt DESC, id DESC`. Filter `type`, `from` (bao gồm), `to` (loại trừ), `documentRef` (khớp chính xác), kết hợp AND. Dòng V67 cũ có thể thiếu số dư trước/sau và chứng từ. Trả `null` cho dữ liệu lịch sử chưa xác minh, giữ delta gốc. `orderId` có giá trị khi có nguồn đơn, `redemptionId` có giá trị khi đổi quà. Điều chỉnh thủ công đi qua membership của BE #85 và có người phê duyệt khác người đề nghị.

Dòng mới của đơn hàng dùng `documentType: ORDER` và `documentRef` là mã đơn. Bút toán hoàn tiền hoặc đối soát khoản hoàn dùng `documentType: REFUND` và `documentRef` là mã hoàn tiền. Customer nhận `actor` và `reason` bằng `null`.

## Quyền và idempotency

| Quyền | Customer | CSKH | Kho | ADMIN | SUPER_ADMIN |
| --- | --- | --- | --- | --- | --- |
| Đọc/đổi/hủy trước bàn giao/yêu cầu xử lý của chính mình | Có | | | | |
| Đọc lượt Admin và lịch sử | | Có | Chỉ đọc lượt | Có | Có |
| Sửa danh mục và tồn | | | | Có | Có |
| Công bố | | | | Có | Có |
| Ghi nhận và xác minh bàn giao | | | Có | Có | Có |
| Hủy trước bàn giao hợp lệ | | Có | | Có | Có |
| Hoàn sau giao, đổi thay thế và xử lý ngoại lệ giao | | | | Có | Có |
| Duyệt hoàn ngoại lệ hoặc duyệt điều chỉnh điểm | | | | | Có |
| Đề nghị điều chỉnh điểm | | | | Có | Có |

CSKH và kho là các nhóm nghiệp vụ Loyalty cấp theo UUID nhân viên STAFF đang hoạt động qua danh sách UUID `app.loyalty.staff.support` và `app.loyalty.staff.warehouse` của backend. STAFF chưa được cấp nhóm không có quyền Loyalty. Kiểm tra quyền và quyền sở hữu lại cho từng request, kể cả replay. Quyền theo tài nguyên chi tiết và giao diện quản lý override thuộc BE #119. BE #113 áp dụng cho thao tác cấp vai trò nền.

`GET /admin/loyalty/capabilities` (staff-session, yêu cầu quyền READ) trả về `data` là mảng quyền Loyalty hiện tại từ cùng kiểm tra actor của các lệnh. Chỉ CSKH có HISTORY/CANCEL, chỉ kho có HANDOVER; ADMIN/SUPER_ADMIN giữ các quyền hiện hữu. STAFF không được cấp nhóm và Customer bị từ chối. Đây là thông tin điều khiển UI, không cấp quyền mới, không xuất UUID của nhóm và không thay kiểm tra trên từng request. Thiếu hoặc lỗi dữ liệu quyền thì UI không hiện thao tác ghi/sổ điểm.

Mỗi lệnh ghi cần `Idempotency-Key` từ 1 đến 100 ký tự. Lưu theo actor, loại lệnh và khóa, hash gồm cả payload chuẩn hóa, ID đường dẫn và phiên bản. Cùng khóa và cùng payload phát lại payload và trạng thái HTTP gốc kể cả lỗi miền đã chốt. Timestamp trên envelope là của lần trả về. Cùng khóa khác payload trả `409 IDEMPOTENCY_KEY_CONFLICT`. Nếu đang xử lý có thể trả `409 IDEMPOTENCY_REQUEST_IN_PROGRESS`. Sau timeout dùng lại khóa. Khi ý định thay đổi hoặc sau lỗi nghiệp vụ đã chốt, dùng khóa mới. Lỗi hạ tầng rollback và cho phép dùng lại khóa. Chi tiết trạng thái hiện tại lấy bằng GET.

`401` thiếu xác thực, `403` thiếu quyền và `404` thiếu tài nguyên hoặc tài nguyên Customer thuộc người khác. Sai định dạng là `400`, dữ liệu không hợp lệ hoặc từ chối điều kiện là `422`, xung đột phiên bản, idempotency và transition là `409`. Danh sách mã miền ở OpenAPI.
