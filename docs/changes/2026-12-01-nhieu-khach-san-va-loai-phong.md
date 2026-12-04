# Nhiều khách sạn: tìm khách sạn, chi tiết khách sạn, loại phòng, điểm đến

## 1. Thông tin

- Ngày: 01/12/2026
- Loại: chức năng mới (thay bản "một khách sạn" ngày 28/11 chưa phát hành)
- Repository và nhánh: api-booking, `feature/multi-hotel-catalog` tách từ `main` (`4d58c25`).
- Trạng thái: đã commit, mở PR
- Căn cứ: Figma WBO đã sửa theo hướng nhiều khách sạn. Page 1: 01 tìm theo điểm đến, 03 danh sách khách sạn, 03b chi tiết khách sạn, 04 chi tiết phòng thuộc khách sạn. Page 2: header khách hàng có Khách sạn · Điểm đến · Dịch vụ & tiện ích.

## 2. Kết quả đã thực hiện

- `GET /api/v1/hotels`: tìm khách sạn theo điểm đến (thành phố, tên, địa chỉ), ngày, số khách, số phòng, khoảng giá. Chỉ trả khách sạn còn ít nhất một loại phòng phù hợp cho toàn bộ `[checkIn, checkOut)`; kèm giá thấp nhất và số loại phù hợp.
- `GET /api/v1/hotels/{id}`: thông tin, chính sách, liên hệ, tiện ích của khách sạn.
- `GET /api/v1/hotels/{id}/room-types`: loại phòng của một khách sạn, đếm phòng bán được cho cả kỳ.
- `GET /api/v1/room-types/{id}`: thêm `hotelName`; không còn giới hạn trong một khách sạn.
- `GET /api/v1/destinations`: thành phố có khách sạn đang bán, số khách sạn, giá thấp nhất.
- Bỏ `GET /api/v1/hotel`, `GET /api/v1/room-types` và `APP_HOTEL_ID` (bản một khách sạn chưa phát hành).
- Ký tự `%`, `_`, `\` trong điểm đến được hiểu là ký tự thường.
- Dữ liệu thử `scripts/dev/seed-catalog.sql`: 4 khách sạn ở Hà Nội, Đà Nẵng (2), Đà Lạt; `remove-seed-catalog.sql` xóa mọi khách sạn có tên bắt đầu `[THỬ]`.

## 3. File đã thêm/sửa/xóa

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/resources/db/migration/V14__hotel_city.sql | Thêm | Cột `hotels.city` (nullable) và index |
| api-booking | src/main/java/com/example/api_booking/repository/HotelCatalogRepository.java | Thêm | Tìm khách sạn, chi tiết, loại phòng theo khách sạn, điểm đến, đếm phòng bán được |
| api-booking | src/main/java/com/example/api_booking/service/HotelService.java | Thêm | Kiểm tra tiêu chí, 404, ghép DTO |
| api-booking | src/main/java/com/example/api_booking/controller/HotelController.java | Thêm | 5 endpoint |
| api-booking | src/main/java/com/example/api_booking/config/SecurityConfig.java | Sửa | Cho phép công khai các đường GET mới |
| api-booking | src/test/java/com/example/api_booking/HotelCatalogApiTests.java | Thêm | 8 test tích hợp trên H2 riêng có 3 khách sạn |
| api-booking | docs/API-CONTRACT.md | Sửa | Mục 10 viết lại cho nhiều khách sạn; bỏ dòng `=======` thừa |
| api-booking | scripts/dev/seed-catalog.sql, remove-seed-catalog.sql | Thêm | Dữ liệu thử nhiều khách sạn |
| api-booking | docs/changes/2026-11-28-mot-khach-san-va-loai-phong.md | Xóa | Thay bằng tài liệu này |

## 4. Ảnh hưởng API, dữ liệu và cấu hình

- Migration mới V14: `ALTER TABLE hotels ADD COLUMN city VARCHAR(100)` + index. Không đổi dữ liệu cũ; khách sạn chưa có `city` vẫn tìm được theo tên/địa chỉ nhưng không hiện ở `/destinations`. Cần điền `city` cho khách sạn hiện có.
- `stash@{0}` (new-main) không có migration ≥ V14 nên không trùng số; khi đưa code quản trị khách sạn vào, form khách sạn cần thêm trường `city`.
- Không có env mới. `GET /api/v1/rooms`, `/services?hotelId=`, `/suggestions?hotelId=` giữ nguyên.
- Database phải dùng locale Unicode (UTF-8 hoặc ICU). Với locale `C`, `lower()` không đổi chữ có dấu nên "đà nẵng" không khớp "Đà Nẵng" (đã thử và xác nhận).

## 5. Kiểm tra đã thực hiện

| Lệnh hoặc kịch bản | Môi trường | Kết quả | Ghi chú |
| --- | --- | --- | --- |
| `.\mvnw.cmd --batch-mode verify` | Local, H2 | Đạt | 27 test (8 test khách sạn) |
| Chạy jar + `seed-catalog.sql`, gọi API bằng curl | PostgreSQL 18 tạm, database ICU | Đạt | 4 khách sạn; "đà nẵng", "SƠN TRÀ" khớp; `%`, `_` trả 0; lọc 3 khách đêm Phòng 201 đã bán loại Deluxe An Hòa; `rooms=2&guests=6` đúng; `/destinations` sắp theo số khách sạn |
| Như trên | PostgreSQL 18 tạm, locale `C` | Lỗi đã biết | Tìm "đà nẵng" trả 0 (xem mục 4) |
| Giao diện web-booking với backend này | Trình duyệt | Đạt | Xem tài liệu thay đổi của web-booking |

## 6. Giới hạn và việc còn lại

- Chưa tìm không dấu ("Da Nang"). Cần `unaccent` hoặc cột tìm kiếm chuẩn hóa nếu muốn.
- Chưa có API quản trị khách sạn/loại phòng và cổng đối tác (Figma 49–61); thuộc nhánh quản trị.
- Đặt phòng theo loại phòng + số phòng chưa làm (nhánh booking).

## 7. Triển khai

1. Merge backend trước (Flyway chạy V14 khi khởi động).
2. Điền `hotels.city` cho dữ liệu thật.
3. Merge frontend `web-booking` sau.

Rollback: revert nhánh. Cột `city` không ảnh hưởng code cũ nên có thể giữ lại.
