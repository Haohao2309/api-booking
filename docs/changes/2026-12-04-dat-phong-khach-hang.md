# Đặt phòng — khách hàng (backend)

## 1. Thông tin

- Ngày: 04/12/2026
- Loại: chức năng mới
- Repository và nhánh: api-booking, `feature/booking-customer-api`, tách từ `feature/multi-hotel-catalog` (PR #12). Merge sau PR #12.
- Phần của đợt "đặt phòng & vận hành đơn" (1/3 việc còn lại). PR vai trò lễ tân/quản trị nằm ở nhánh `feature/booking-staff-api`, tách từ nhánh này.
- Căn cứ: Figma WBO Page 1, màn 04 (chọn phòng) → điền booking → 44 (Đơn của tôi), UC hủy đơn.

## 2. Kết quả đã thực hiện

- `POST /api/v1/bookings` (CUSTOMER): đặt N phòng của một loại phòng cho `[checkIn, checkOut)`, kèm dịch vụ và ghi chú. Server chọn phòng trống theo id, tính tiền, tạo đơn `PENDING`, giữ phòng bằng `room_inventory` trạng thái `HELD` không hết hạn. Bắt buộc `Idempotency-Key`; gửi lại cùng khóa trả đúng đơn cũ.
- `GET /api/v1/bookings/me` (CUSTOMER): đơn của tôi, phân trang server, lọc trạng thái.
- `GET /api/v1/bookings/{id}`: chủ đơn hoặc nhân viên; người khác 404.
- `POST /api/v1/bookings/{id}/cancel`: chủ đơn hủy đơn `PENDING`/`CONFIRMED` trước giờ nhận phòng; phòng được giải phóng ngay.
- Đơn `CHECKED_IN` cũng được tính là chiếm phòng trong tìm khách sạn/loại phòng và danh sách phòng.
- Ghi `audit_events` khi tạo và hủy đơn.

Contract: `docs/API-CONTRACT.md` mục 11.

## 3. File đã thêm/sửa/xóa

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/resources/db/migration/V15__booking_stay_lifecycle.sql | Thêm | Trạng thái `CHECKED_IN`; cột người/thời điểm hủy, nhận, trả phòng; `room_type_id`, `room_count`, `note`; index theo khách sạn |
| api-booking | src/main/java/com/example/api_booking/service/BookingService.java | Thêm | Tạo, xem, hủy đơn; kiểm tra quyền chủ đơn |
| api-booking | src/main/java/com/example/api_booking/controller/BookingController.java | Thêm | 4 endpoint khách hàng |
| api-booking | src/main/java/com/example/api_booking/dto/BookingRequest.java | Sửa | Đặt theo loại phòng + số phòng (bản cũ chọn phòng cụ thể, chưa dùng ở đâu) |
| api-booking | src/main/java/com/example/api_booking/repository/BookingRepository.java | Sửa | Đọc/ghi đơn theo mô hình mới; khóa phòng trống; giữ `overlaps/active/booked` |
| api-booking | src/main/java/com/example/api_booking/repository/InventoryRepository.java | Sửa | Cho phép giữ phòng không hết hạn |
| api-booking | src/main/java/com/example/api_booking/repository/HotelCatalogRepository.java, RoomRepository.java | Sửa | Tính `CHECKED_IN` là chiếm phòng |
| api-booking | src/main/java/com/example/api_booking/entity/Booking.java | Xóa | Record cũ không còn dùng |
| api-booking | src/main/java/com/example/api_booking/config/SecurityConfig.java | Sửa | `POST /bookings`, `GET /bookings/me` chỉ CUSTOMER |
| api-booking | src/test/java/com/example/api_booking/BookingApiTests.java | Thêm | 5 test tích hợp |
| api-booking | docs/API-CONTRACT.md | Sửa | Mục 11 |

## 4. Ảnh hưởng dữ liệu

- V15 chỉ thêm cột/ràng buộc/index, không đổi dữ liệu cũ. Đơn cũ không có `room_type_id`/`room_count` vẫn đọc được (coi là 1 phòng).
- Ràng buộc trạng thái `ck_booking_lifecycle_status` (từ V7) được tạo lại với thêm `CHECKED_IN`.

## 5. Kiểm tra đã thực hiện

| Lệnh | Môi trường | Kết quả |
| --- | --- | --- |
| `.\mvnw.cmd --batch-mode verify` | Local, H2 | Đạt, 32 test (5 test đặt phòng) |

Các test đặt phòng kiểm tra:

- tính tiền phòng + dịch vụ, bỏ qua `totalPrice` client gửi;
- gửi lại cùng khóa không tạo đơn thứ hai;
- hết phòng trả 409, ở nối tiếp ngày trả/nhận vẫn đặt được;
- catalog không còn đếm phòng đã giữ;
- hủy giải phóng phòng, hủy lần hai 409;
- các lỗi đầu vào, dịch vụ khách sạn khác, loại phòng không tồn tại;
- khách khác không xem/hủy được (404);
- chưa đăng nhập 401.

## 6. Giới hạn và giả định

- Chưa có thanh toán: đơn `PENDING` giữ phòng cho tới khi khách sạn xác nhận hoặc có người hủy. Giữ chỗ có hạn chờ thanh toán (Figma 37a/37b) và hoàn tiền theo `freeCancelUntil` làm ở đợt thanh toán.
- Chưa gửi email/thông báo khi tạo hoặc hủy đơn.
- Đổi ngày/đổi phòng chưa làm.
- Chưa chạy trên PostgreSQL thật cho riêng phần này (CI của PR sẽ chạy jar với PostgreSQL 17).

## 7. Triển khai

Merge PR #12 trước, rồi PR này (Flyway chạy V15). Rollback: revert nhánh; các cột V15 có thể giữ lại.
