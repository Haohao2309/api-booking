# Đối soát thanh toán và hoàn tiền — lễ tân và quản trị (backend)

## 1. Thông tin

- Ngày: 05/12/2026
- Loại: chức năng mới (đợt 2)
- Repository và nhánh: api-booking, `feature/payment-staff-api`, tách từ `feature/payment-customer-api`. Merge sau PR thanh toán khách hàng.
- Vai trò: `ADMIN` (ghi nhận tiền), `RECEPTIONIST` (chỉ xem).
- Căn cứ: thiết kế 06 (C / chờ xác minh giao dịch, nguyên tắc đối soát), 13 (hoàn tiền theo dõi riêng, không khẳng định khách đã nhận tiền khi chưa có kết quả).

## 2. Kết quả đã thực hiện

- `GET /api/v1/payments`: danh sách thanh toán, lọc trạng thái, khoản cần xử lý (`review=true`), tìm theo mã thanh toán/mã đơn/email.
- `POST /api/v1/payments/{id}/confirm`: ADMIN ghi nhận chuyển khoản webhook bỏ sót, cùng quy tắc với webhook.
- `POST /api/v1/payments/{id}/refund`: ADMIN mở hoàn tiền cho khoản tới muộn/thừa.
- `GET /api/v1/refunds`, `POST /api/v1/refunds/{id}/complete`: theo dõi và ghi nhận đã chuyển trả.
- Email `REFUND_REQUESTED`, `REFUND_COMPLETED`; `audit_events` cho mọi thao tác ghi nhận tiền.

Contract: `docs/API-CONTRACT.md` mục 14.

## 3. File đã thêm/sửa

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/java/com/example/api_booking/service/PaymentDeskService.java | Thêm | Quy tắc quyền và nghiệp vụ đối soát |
| api-booking | src/main/java/com/example/api_booking/controller/PaymentDeskController.java | Thêm | 5 endpoint |
| api-booking | src/main/java/com/example/api_booking/repository/PaymentRepository.java | Sửa | Danh sách thanh toán/hoàn tiền cho quầy, hoàn tất hoàn tiền |
| api-booking | src/main/java/com/example/api_booking/config/SecurityConfig.java | Sửa | GET cho ADMIN/RECEPTIONIST, POST chỉ ADMIN |
| api-booking | src/test/java/com/example/api_booking/PaymentDeskApiTests.java | Thêm | 3 test |
| api-booking | docs/API-CONTRACT.md | Sửa | Mục 14 |

## 4. Database

Không có migration mới (dùng V16/V17 của PR khách hàng).

## 5. Giả định cần chốt

- Lễ tân chỉ xem; ghi nhận tiền và hoàn tiền chỉ ADMIN.
- ADMIN ghi nhận tay luôn theo đúng số tiền của yêu cầu; nếu khách chuyển thiếu, ADMIN chỉ ghi nhận khi đã đủ.
- Lễ tân/ADMIN thấy thanh toán của mọi khách sạn (chưa phân công nhân viên theo khách sạn).

## 6. Kiểm tra

- `.\mvnw.cmd --batch-mode verify`: 44/44 test đạt (3 test đối soát).
- Test: tiền tới muộn → lễ tân thấy nhưng không hoàn được → ADMIN mở hoàn → hoàn tất có mã giao dịch, chặn làm lại, email; ADMIN ghi nhận tay → đơn xác nhận, chặn ghi lặp, chặn hoàn khoản đã áp; khách hàng/không đăng nhập bị chặn.

## 7. Giới hạn còn lại

- Chưa đối chiếu tự động với sao kê; chưa có trạng thái hoàn tiền thất bại từ giao diện (cột `FAILED` có sẵn).
