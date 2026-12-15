# Vận hành khách sạn: phân công lễ tân, buồng phòng, phân phòng, catalog phụ (backend)

## 1. Thông tin

- Ngày: 14/12/2026
- Loại: chức năng mới
- Repository và nhánh: api-booking, `feature/ops-staff-api`, tách từ `main`.
- Vai trò: `ADMIN`, `RECEPTIONIST`. Phần khách hàng (đổi ngày, thông báo, phiếu xác nhận) ở PR `feature/stay-customer-api`.

## 2. Kết quả đã thực hiện

- Phân công lễ tân theo khách sạn; lễ tân chỉ thấy đơn, thanh toán, hoàn tiền, buồng phòng của khách sạn mình.
- Bảng buồng phòng: trạng thái sạch/bẩn/đang dọn, khách đang ở, khách đến, khách đi hôm nay. Trả phòng → phòng bẩn; nhận phòng cần phòng sạch.
- Phân phòng: đổi khách sang phòng trống cùng loại cho các đêm còn lại, giá không đổi.
- Quản trị dịch vụ thêm, gợi ý lân cận, tiện ích (và tiện ích của từng loại phòng), ảnh phòng.

Contract: `docs/API-CONTRACT.md` mục 16.

## 3. File chính

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/java/db/migration/V18__Refund_many_per_payment.java | Thêm | Bỏ unique `refunds.payment_id` |
| api-booking | src/main/resources/db/migration/V19__staff_hotels_housekeeping_stay_changes.sql | Thêm | `staff_hotels`, cột buồng phòng, `read_at`, `BALANCE`, mẫu email |
| api-booking | service/StaffAccess.java, repository/StaffHotelRepository.java | Thêm | Phạm vi khách sạn của nhân viên |
| api-booking | service/HousekeepingService.java, repository/RoomOpsRepository.java | Thêm | Buồng phòng, dòng phòng của đơn, đổi phòng |
| api-booking | service/CatalogExtrasService.java, repository/CatalogExtrasRepository.java, dto/*AdminRequest.java, dto/AmenityRequest.java | Thêm | Catalog phụ |
| api-booking | controller/AdminExtrasController.java, controller/StaffController.java | Thêm | Endpoint mới |
| api-booking | service/BookingService.java, PaymentService.java, PaymentDeskService.java, AccountAdminService.java | Sửa | Phạm vi khách sạn, kiểm tra phòng sạch, đổi phòng, phân công |
| api-booking | repository/BookingRepository.java, PaymentRepository.java | Sửa | Lọc theo khách sạn được phân công; trạng thái hoàn tiền mới nhất |
| api-booking | controller/BookingController.java, config/SecurityConfig.java | Sửa | Endpoint đổi phòng; quyền mới |
| api-booking | src/test/.../OperationsApiTests.java | Thêm | 3 test |
| api-booking | src/test/.../BookingStaffApiTests.java, PaymentApiTests.java, PaymentDeskApiTests.java | Sửa | Phân công khách sạn cho lễ tân test; `MOVE_ROOM` |

## 4. Giả định cần chốt

- Lễ tân không được phân công khách sạn nào thì không thấy gì (danh sách rỗng).
- Bảng buồng phòng do lễ tân cập nhật (chưa có vai trò nhân viên buồng phòng riêng).
- "Hôm nay" trên bảng buồng phòng theo giờ Việt Nam cho mọi khách sạn.
- Ảnh là đường dẫn https có sẵn; chưa có tải ảnh lên máy chủ.

## 5. Kiểm tra

- `.\mvnw.cmd --batch-mode verify`: 50/50 test đạt (3 test mới).

## 6. Giới hạn

- Chưa có vai trò nhân viên buồng phòng, tải ảnh lên, khóa phiên bản cho dịch vụ/gợi ý (người lưu sau ghi đè).
