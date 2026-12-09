# Vận hành đơn — lễ tân và quản trị (backend)

## 1. Thông tin

- Ngày: 04/12/2026
- Loại: chức năng mới
- Repository và nhánh: api-booking, `feature/booking-staff-api`, tách từ `feature/booking-customer-api`. Merge sau PR đặt phòng khách hàng.
- Vai trò: `ADMIN`, `RECEPTIONIST`.
- Căn cứ: Figma WBO Page 2 (quầy lễ tân, quản trị đơn), README mục phân quyền (ADMIN/RECEPTIONIST xem toàn bộ booking, confirm/check-in/check-out).

## 2. Kết quả đã thực hiện

- `GET /api/v1/bookings`: danh sách mọi đơn, lọc `status`, `hotelId`, `q` (mã đơn/email khách), phân trang server.
- `POST /api/v1/bookings/{id}/confirm`: `PENDING` → `CONFIRMED`, giữ phòng chuyển `BOOKED`.
- `POST /api/v1/bookings/{id}/check-in`: `CONFIRMED` → `CHECKED_IN`, chỉ trong kỳ lưu trú theo giờ khách sạn.
- `POST /api/v1/bookings/{id}/check-out`: `CHECKED_IN` → `COMPLETED`, giải phóng các đêm từ hôm nay (trả phòng sớm).
- `POST /api/v1/bookings/{id}/cancel`: nhân viên hủy `PENDING`/`CONFIRMED` với lý do bắt buộc.
- `GET /api/v1/bookings/{id}` trả `actions` theo vai trò nhân viên.
- Ghi `audit_events` cho mọi thao tác của nhân viên.

Contract: `docs/API-CONTRACT.md` mục 12.

## 3. File đã thêm/sửa

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/java/com/example/api_booking/service/BookingService.java | Sửa | Danh sách, xác nhận, nhận/trả phòng, hủy bởi nhân viên; `actions` cho nhân viên |
| api-booking | src/main/java/com/example/api_booking/controller/BookingController.java | Sửa | 4 endpoint nhân viên |
| api-booking | src/main/java/com/example/api_booking/repository/BookingRepository.java | Sửa | Cập nhật trạng thái có điều kiện |
| api-booking | src/main/java/com/example/api_booking/repository/InventoryRepository.java | Sửa | `releaseFrom` cho trả phòng sớm |
| api-booking | src/main/java/com/example/api_booking/config/SecurityConfig.java | Sửa | Chặn HTTP cho ADMIN/RECEPTIONIST |
| api-booking | src/test/java/com/example/api_booking/BookingStaffApiTests.java | Thêm | 4 test tích hợp |
| api-booking | docs/API-CONTRACT.md | Sửa | Mục 12 |

Không có migration mới (dùng V15 của PR khách hàng).

## 4. Kiểm tra đã thực hiện

| Lệnh | Môi trường | Kết quả |
| --- | --- | --- |
| `.\mvnw.cmd --batch-mode verify` | Local, H2 | Đạt, 36 test (4 test lễ tân) |

Các test lễ tân kiểm tra:

- luồng đủ: lọc, tìm theo mã, xác nhận, nhận phòng, trả phòng sớm rồi đặt lại được đêm đã trả;
- thao tác lặp hoặc sai thứ tự trả 409;
- chưa tới ngày thì không nhận phòng được;
- nhân viên hủy phải ghi lý do, có audit, phòng được giải phóng;
- khách hàng gọi API lễ tân nhận 403, chưa đăng nhập 401.

## 5. Giới hạn và giả định

- Giả định: lễ tân được thao tác ở mọi khách sạn vì chưa có bảng phân công nhân viên–khách sạn. Cần chốt khi làm quản trị tài khoản (đợt 3).
- Chưa có no-show tự động, đổi phòng khi nhận phòng, thu tiền tại quầy, hóa đơn (đợt thanh toán).
- Trả phòng không kiểm tra công nợ vì chưa có thanh toán.

## 6. Triển khai

Merge sau PR đặt phòng khách hàng. Rollback: revert nhánh (không có schema riêng).
