# Danh mục địa chỉ Việt Nam hai cấp

Nguồn pháp lý là [Quyết định 19/2025/QĐ-TTg](https://vanban.chinhphu.vn/?classid=1&docid=214409&pageid=27160&typegroupid=5) và các cập nhật công bố tại [Danh mục hành chính của Cục Thống kê](https://danhmuchanhchinh.nso.gov.vn/). Mã tỉnh giữ 2 chữ số, mã xã giữ 5 chữ số. Lưu và truyền mã dạng chuỗi để giữ số 0 đầu.

Migration V65 nạp 34 tỉnh/thành phố và 3.321 xã/phường/đặc khu. Dữ liệu máy đọc được lấy từ [Địa Chỉ Việt](https://diachiviet.com/du-lieu-mo/) tại [revision 17bc7dd](https://github.com/HuyChuong/vietnam-administrative-units/tree/17bc7dd44aa71b1aff671664c6ccb2bd21ed5e32), giấy phép [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Dữ liệu nguồn dùng văn bản có hiệu lực đến 20/09/2026. Bản nhập chỉ chọn mã, tên đầy đủ tiếng Việt và mã tỉnh của xã, rồi sắp xếp theo mã. Cặp mã xã và tỉnh của toàn bộ danh mục khớp [bộ đối chiếu v5.2.0](https://github.com/thanglequoc/vietnamese-provinces-database/tree/v5.2.0). Tên Thành phố Quảng Ninh, Thành phố Bắc Ninh và Thành phố Đồng Nai phản ánh danh mục năm 2026. [Điều chỉnh Hà Nội–Phú Thọ](https://xaydungchinhsach.chinhphu.vn/dieu-chinh-dia-gioi-don-vi-hanh-chinh-cap-tinh-cap-xa-119261126224954866.htm) có mốc hiệu lực ngày 01/01/2027 ở cấp xã và chuyển một phần địa bàn giữa các đơn vị hiện hữu.

| API | Response data |
| --- | --- |
| GET /api/v1/locations/provinces | Danh sách tỉnh hoạt động, mỗi bản ghi có code và name. |
| GET /api/v1/locations/provinces/{provinceCode}/wards | Danh sách xã hoạt động thuộc tỉnh với code, name và provinceCode. Tỉnh không hợp lệ trả 404. |

Tạo địa chỉ cần `provinceCode` và `wardCode`. Sửa địa giới gửi đồng thời hai mã. Backend dùng `AddressCatalog.resolve` để đối chiếu cặp mã và lấy tên chính thức qua một truy vấn có index. Các địa chỉ đang lưu chưa có mã tiếp tục đọc được. Khách có thể chọn lại địa giới khi sửa địa chỉ. Các snapshot đơn hàng, đơn đổi và hóa đơn lưu tên và mã tại thời điểm ghi nhận. Bản ghi lịch sử giữ quận/huyện nếu có.

Customer Web và Backend cần triển khai cùng đợt vì giao diện cũ gửi tên hành chính thay vì mã. Kiểm tra môi trường thử của nhà vận chuyển trước khi chuyển luồng giao hàng thật.

## Nạp danh mục có nguồn xác minh

Chuẩn bị hai tệp UTF-8. Tệp tỉnh có header `code,name`, tệp xã có header `code,province_code,name`. Giữ mã dưới dạng chuỗi kể cả các số 0 đầu. Dùng `scripts/make_address_catalog_sql.py` với `--provinces`, `--wards`, `--expected-provinces` và `--expected-wards` lấy từ nguồn cùng phiên bản. Công cụ kiểm tra số lượng, cấu trúc mã, trùng lặp và quan hệ cha/con rồi ghi SQL ra stdout cùng SHA-256 của hai tệp.

Đối chiếu SQL với nguồn và thử trên DB cô lập trước. Tùy chọn `--deactivate-absent` chỉ dành cho bản danh mục thay thế đầy đủ đã xác minh. Các mã được vô hiệu hóa vẫn giữ trong danh mục và có thể được tra lại bằng snapshot đã phát sinh.
