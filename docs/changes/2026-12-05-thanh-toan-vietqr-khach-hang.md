# Thanh toán chuyển khoản VietQR, giữ phòng có hạn, hoàn tiền khi hủy, email — khách hàng (backend)

## 1. Thông tin

- Ngày: 05/12/2026
- Loại: chức năng mới (đợt 2: thanh toán, hoàn tiền, thông báo)
- Repository và nhánh: api-booking, `feature/payment-customer-api`, tách từ `feature/booking-staff-api`. Merge sau PR vận hành đơn lễ tân.
- Vai trò: `CUSTOMER` (cùng webhook ngân hàng chạy không cần đăng nhập). Phần đối soát/hoàn tiền của nhân viên ở PR `feature/payment-staff-api`.
- Căn cứ: Figma 37a (chọn thanh toán toàn bộ/đặt cọc 30%, VietQR), 37b (chuyển khoản qua mã QR, giữ phòng 15 phút), thiết kế 06 và 13 (hết hạn giữ, đối soát, hoàn tiền đang xử lý), user flow B.

## 2. Kết quả đã thực hiện

- Đơn mới giữ phòng 15 phút (`BOOKING_HOLD_MINUTES`). Job mỗi 30 giây chuyển đơn chưa trả tiền sang `EXPIRED`, mở bán lại phòng và gửi email. Phòng hết hạn giữ được tính trống ngay, kể cả trước khi job chạy.
- `POST /api/v1/bookings/{id}/payments`: khách tạo yêu cầu chuyển khoản toàn bộ hoặc cọc 30%. Có `Idempotency-Key`, tối đa 5 yêu cầu mỗi đơn.
- `GET /api/v1/payments/{id}`: thông tin chuyển khoản và chuỗi VietQR để vẽ mã; giao diện hỏi lại để biết tiền đã về.
- `POST /api/v1/payments/bank-transfers/webhook`: nhận báo có từ SePay. Đúng mã, đúng số tiền: đơn tự xác nhận. Sai số tiền, tiền tới muộn, tiền thừa: giữ lại cho nhân viên xử lý, không áp vào đơn.
- Khối `payment` trong chi tiết đơn: hạn giữ, tiền cọc, đã trả, còn phải trả, các yêu cầu thanh toán và hoàn tiền; `actions` thêm `PAY`.
- Hủy đơn đã thanh toán: khách chỉ tự hủy trước hạn hủy miễn phí; mỗi khoản đã trả tạo yêu cầu hoàn đủ tiền.
- Email qua hàng đợi `notifications` + job gửi (khi `MAIL_ENABLED=true`): đã nhận tiền, nhân viên xác nhận, hủy, hết hạn, hoàn tiền.

Contract: `docs/API-CONTRACT.md` mục 13 (mục 11 cập nhật trạng thái và hủy).

## 3. File đã thêm/sửa

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | src/main/java/db/migration/V16__Payment_bank_transfer_checks.java | Thêm | Đổi ràng buộc không tên của `payments` sang ràng buộc có tên, thêm `VIETQR`, `EXPIRED` |
| api-booking | src/main/resources/db/migration/V17__payment_hold_refund_notifications.sql | Thêm | Cột hình thức/hạn/tiền nhận/người xác nhận; người yêu cầu/hoàn tiền; index; mẫu email |
| api-booking | src/main/java/com/example/api_booking/service/PaymentService.java | Thêm | Tạo yêu cầu, xem, webhook, ghi nhận tiền |
| api-booking | src/main/java/com/example/api_booking/controller/PaymentController.java | Thêm | 3 endpoint thanh toán |
| api-booking | src/main/java/com/example/api_booking/service/VietQr.java | Thêm | Chuỗi VietQR EMVCo + CRC |
| api-booking | src/main/java/com/example/api_booking/service/BankTransferSettings.java | Thêm | Tài khoản nhận và khóa webhook từ biến môi trường |
| api-booking | src/main/java/com/example/api_booking/service/BookingExpiryJob.java | Thêm | Hết hạn giữ phòng |
| api-booking | src/main/java/com/example/api_booking/service/Notifier.java, NotificationDispatcher.java | Thêm | Xếp hàng và gửi email |
| api-booking | src/main/java/com/example/api_booking/config/SchedulingConfig.java | Thêm | Bật job (`app.jobs.enabled`) |
| api-booking | src/main/java/com/example/api_booking/service/BookingService.java | Sửa | Hạn giữ, hết hạn, hủy → hoàn tiền, khối `payment`, `PAY` |
| api-booking | src/main/java/com/example/api_booking/repository/PaymentRepository.java | Viết lại | Yêu cầu thanh toán, sự kiện ngân hàng, hoàn tiền (code cũ không được dùng) |
| api-booking | src/main/java/com/example/api_booking/repository/BookingRepository.java, InventoryRepository.java, NotificationRepository.java | Sửa | Hạn giữ, hết hạn, nhận lại phòng hết hạn giữ, email có số tiền |
| api-booking | src/main/java/com/example/api_booking/config/SecurityConfig.java | Sửa | Webhook công khai, bỏ CSRF riêng webhook; tạo thanh toán chỉ CUSTOMER |
| api-booking | src/main/resources/application.properties, .env.example, src/test/resources/application-test.properties | Sửa | Biến `PAYMENT_*`, `BOOKING_HOLD_MINUTES`; tắt job khi test |
| api-booking | src/test/java/com/example/api_booking/PaymentApiTests.java | Thêm | 5 test |
| api-booking | src/test/java/com/example/api_booking/BookingApiTests.java | Sửa | `actions` có `PAY` |
| api-booking | docs/API-CONTRACT.md | Sửa | Mục 11, 13 |

## 4. Database

- `V16` (Java, giống cách V7 làm): tìm và bỏ 2 ràng buộc CHECK không tên của `payments`, thêm `ck_payment_provider` (`STRIPE`, `VNPAY`, `VIETQR`) và `ck_payment_status` (`PENDING`, `PAID`, `FAILED`, `EXPIRED`).
- `V17` (SQL): `payments.payment_option`, `expires_at`, `received_amount`, `confirmed_by`; `refunds.requested_by`, `completed_by`; index `ix_booking_hold`, `ix_refund_status`; cập nhật 2 mẫu email cũ, thêm 4 mẫu.
- Chỉ thêm cột/ràng buộc; dữ liệu cũ giữ nguyên. Đơn `PENDING` cũ không có hạn giữ nên không bị hết hạn.

## 5. Giả định cần chốt

- Cổng thanh toán: chỉ chuyển khoản VietQR, nhận báo có qua SePay (webhook `Apikey`). VNPAY/MoMo/thẻ chưa làm vì cần hợp đồng và khóa merchant.
- Cọc 30% làm tròn 1.000 ₫; phần còn lại trả tại khách sạn.
- Giữ phòng 15 phút theo Figma 37a.
- Khách tự hủy đơn đã thanh toán chỉ trước hạn hủy miễn phí (24 giờ trước giờ nhận phòng) và được hoàn đủ; sau hạn phải liên hệ khách sạn. Nhân viên hủy luôn hoàn đủ.
- Tiền chuyển khoản được khách sạn chuyển trả thủ công; hệ thống chỉ theo dõi.

## 6. Kiểm tra

- `.\mvnw.cmd --batch-mode verify`: 41/41 test đạt (5 test thanh toán).
- Test thanh toán: chuyển đủ → đơn xác nhận, phòng `BOOKED`; webhook lặp, sai khóa; cọc và sai số tiền; giữ phòng hết hạn, người khác đặt lại phòng, tiền tới muộn → `LATE_PAYMENT`; đã trả và quá hạn hủy miễn phí → khách không hủy được, nhân viên hủy mở hoàn tiền; chuỗi VietQR.

## 7. Cách cấu hình và thử lại

1. Đặt `PAYMENT_BANK_BIN` (mã BIN 6 số của ngân hàng), `PAYMENT_BANK_NAME`, `PAYMENT_ACCOUNT_NUMBER`, `PAYMENT_ACCOUNT_NAME`.
2. Trên SePay: tạo webhook tới `https://<domain>/api/v1/payments/bank-transfers/webhook`, kiểu xác thực API Key, đặt cùng giá trị với `PAYMENT_WEBHOOK_KEY`.
3. Đặt phòng → tạo yêu cầu thanh toán → chuyển khoản đúng nội dung; hoặc giả lập bằng `curl` gửi webhook với khóa thử.

## 8. Giới hạn còn lại

- Chưa có cổng VNPAY/MoMo/thẻ, hóa đơn/chứng từ PDF, gửi lại email từ giao diện, SMS.
- Hoàn tiền không tự động; nhân viên ghi nhận ở PR lễ tân/quản trị.
