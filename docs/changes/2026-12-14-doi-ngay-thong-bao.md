# Đổi ngày lưu trú, thanh toán phần còn lại, thông báo trong web, phiếu xác nhận (backend)

## 1. Thông tin

- Ngày: 14/12/2026
- Loại: chức năng mới
- Repository và nhánh: api-booking, `feature/stay-customer-api`, tách từ `feature/ops-staff-api`. Merge sau PR vận hành khách sạn.
- Vai trò: `CUSTOMER` (lễ tân/quản trị dùng chung endpoint đổi ngày).

## 2. Kết quả đã thực hiện

- Báo giá và đổi ngày lưu trú; rẻ hơn thì mở hoàn chênh lệch, đắt hơn thì thành khoản còn phải trả.
- Thanh toán phần còn lại bằng VietQR (`BALANCE`).
- Hoàn tiền nhiều lần trên một khoản thanh toán; hủy đơn hoàn phần còn lại.
- Thông báo trong web: danh sách, số chưa đọc, đánh dấu đã đọc; thông báo khi tạo đơn và khi đổi ngày.
- Chi tiết đơn có thông tin liên hệ khách sạn cho phiếu xác nhận.

Contract: `docs/API-CONTRACT.md` mục 17.

## 3. File chính

| Repository | Đường dẫn file | Loại thay đổi | Vai trò |
| --- | --- | --- | --- |
| api-booking | service/BookingService.java | Sửa | Đổi ngày, hoàn từng phần, `CHANGE_DATES`, `PAY_BALANCE`, thông tin khách sạn, thông báo tạo đơn |
| api-booking | service/PaymentService.java, PaymentDeskService.java | Sửa | `BALANCE`; tính tiền theo số đã trả trừ hoàn |
| api-booking | repository/BookingRepository.java, PaymentRepository.java, RoomOpsRepository.java | Sửa | Tìm phòng bỏ qua đêm của chính đơn; đổi ngày; hoàn từng phần |
| api-booking | controller/InboxController.java, repository/InboxRepository.java | Thêm | Thông báo trong web |
| api-booking | controller/BookingController.java, config/SecurityConfig.java | Sửa | Endpoint đổi ngày; quyền thông báo |
| api-booking | src/test/.../StayChangeApiTests.java | Thêm | 4 test |
| api-booking | src/test/.../BookingApiTests.java, BookingStaffApiTests.java, PaymentApiTests.java | Sửa | `CHANGE_DATES`, thông báo `BOOKING_CREATED` |

## 4. Giả định cần chốt

- Đổi ngày tính lại tiền phòng theo giá hiện tại (đã chốt), dịch vụ giữ nguyên số lượng và giá lúc đặt.
- Khách chỉ tự đổi trước hạn hủy miễn phí; sau đó liên hệ khách sạn.
- Phiếu xác nhận in từ trình duyệt (không cần thư viện PDF phía server); không phải hóa đơn VAT.

## 5. Kiểm tra

- `.\mvnw.cmd --batch-mode verify`: 54/54 test đạt (4 test mới).

## 6. Giới hạn

- Chưa đổi loại phòng/số phòng khi đổi ngày; chưa có VNPAY/MoMo (để sau theo yêu cầu).
