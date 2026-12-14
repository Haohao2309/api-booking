# Thanh toán qua cổng VNPAY (sandbox)

## Mục tiêu
Khách trả tiền đơn (toàn bộ, đặt cọc 30% hoặc phần còn lại) qua VNPAY: thẻ ATM nội địa, Visa/Master, QR ngân hàng. Chạy song song với chuyển khoản VietQR.

## Luồng
1. Khách chọn "VNPAY" → `POST /api/v1/bookings/{id}/payments` `{option, method:"VNPAY"}` → nhận `payUrl` đã ký → trình duyệt chuyển sang VNPAY.
2. Trả tiền xong, VNPAY chuyển về `VNPAY_RETURN_URL` (trang `/payments/vnpay/return` của web) và gọi IPN `GET /api/v1/payments/vnpay/ipn`.
3. Trang quay về gửi nguyên query string sang `GET /api/v1/payments/vnpay/return`. IPN và trang quay về dùng chung quy tắc; cái nào tới trước ghi nhận, cái sau nhận "đã xử lý".
4. Ghi nhận như webhook VietQR: đơn `PENDING` → `CONFIRMED`, email `PAYMENT_RECEIVED`; tiền về muộn giữ lại để hoàn.

## Luồng lỗi
- Sai chữ ký → IPN `97`, trang quay về 400; không đổi dữ liệu.
- Sai số tiền → `04`; không tìm thấy mã → `01`; đã xử lý → `02`.
- Khách hủy / thẻ lỗi → yêu cầu `FAILED`, đơn vẫn chờ thanh toán; khách tạo yêu cầu mới (tối đa 5).

## Bảo mật
- Chỉ ghi tiền từ dữ liệu có chữ ký HMAC-SHA512 của VNPAY (so sánh thời gian hằng); không tin tham số trình duyệt nếu thiếu chữ ký.
- `VNPAY_HASH_SECRET` chỉ trong `.env`, không log, không trả về client.
- Số tiền và mã TMN được đối chiếu với yêu cầu đã lưu.

## Schema
Không có migration mới: `payments.provider` đã cho phép `VNPAY` từ V16; `merchant_reference` (`WBOTT…`) dùng làm `vnp_TxnRef`; `provider_transaction_id` = `VNPAY-<vnp_TransactionNo>`.

## File
| File | Loại |
| --- | --- |
| `service/Vnpay.java` | Thêm: ký URL, kiểm tra chữ ký, đổi số tiền |
| `service/VnpaySettings.java` | Thêm: cấu hình từ biến môi trường |
| `service/PaymentService.java` | Sửa: `method`, `payUrl`, xử lý kết quả VNPAY |
| `service/BookingService.java` | Sửa: `payment.paymentMethods`, `PAY_BALANCE` khi có bất kỳ phương thức nào |
| `repository/PaymentRepository.java` | Sửa: `create`/`byReference` theo provider, `failed` |
| `controller/PaymentController.java` | Sửa: IPN, trang quay về |
| `config/SecurityConfig.java` | Sửa: 2 endpoint VNPAY public |
| `application.properties`, `.env.example`, `application-test.properties` | Sửa: `VNPAY_*` |
| `VnpayApiTests.java` | Thêm: 5 test |
| `docs/API-CONTRACT.md` §18, `README.md` | Sửa |

## Cấu hình
```
VNPAY_ENABLED=true
VNPAY_TMN_CODE=<từ email VNPAY>
VNPAY_HASH_SECRET=<từ email VNPAY>
VNPAY_PAY_URL=https://sandbox.vnpayment.vn/paymentv2/vpcpay.html
VNPAY_RETURN_URL=http://localhost:5173/payments/vnpay/return
```
Thẻ test sandbox: NCB `9704198526191432198`, NGUYEN VAN A, 07/15, OTP `123456`.

## Kiểm tra
- `mvnw --batch-mode verify`: 59/59 test đạt (thêm `VnpayApiTests`: URL ký đúng, IPN xác nhận một lần, trang quay về tự xác nhận khi không có IPN, chữ ký giả/sai tiền/mã lạ, khách hủy rồi trả lại).

- Chạy thật với VNPAY sandbox (PostgreSQL có dữ liệu seed, frontend `feature/vnpay-ui`): đơn 250.000 ₫ trả bằng thẻ test NCB + OTP → VNPAY chuyển về, đơn `CONFIRMED`, `payments` `PAID` với `VNPAY-<mã giao dịch>`. Đơn thứ hai bấm hủy trên VNPAY (`vnp_ResponseCode=24`, `vnp_TransactionStatus=02`) → yêu cầu `FAILED`, đơn vẫn `PENDING`, trang báo "Bạn đã hủy giao dịch".

## Giới hạn
- IPN cần URL công khai; chạy local thì trang quay về xác nhận thay. Khi triển khai thật, đăng ký IPN URL `https://<domain>/api/v1/payments/vnpay/ipn` với VNPAY.
- Chưa gọi API hoàn tiền/tra cứu giao dịch của VNPAY; hoàn tiền làm tay trên cổng quản trị VNPAY.
- `VNPAY_API_URL` trong `.env` chưa dùng.

## Phụ thuộc
Nhánh nối tiếp `feature/stay-customer-api` (dùng `BALANCE`, `netPaid`). Frontend: `web-booking` `feature/vnpay-ui`.
