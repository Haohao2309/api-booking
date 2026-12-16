# Quy trình viết test và test theo nghiệp vụ

## 1. Thông tin

- Ngày: 16/12/2026
- Loại: kiểm thử, tài liệu, cấu hình CI
- Repository và nhánh: api-booking, `feature/business-tests` tách từ `main` (`2d5beec`)
- Trạng thái: đã commit và push, chưa mở PR

## 2. Kết quả đã thực hiện

- Quy trình viết test lấy kết quả mong đợi từ nghiệp vụ, không lấy từ code.
- Bảng 57 quy tắc về đặt phòng, hủy, thanh toán, đổi ngày, vận hành, đồng thời; mỗi quy tắc có nguồn và test.
- CI chạy thêm các test này trên PostgreSQL 17. Trước đó chưa có test tự động nào cho nhiều người thao tác cùng lúc.
- Phát hiện một lỗi về tiền (DN-09) và bốn câu hỏi nghiệp vụ cần chốt, ghi trong `docs/NGHIEP-VU-VA-TEST.md`.
- Không đổi code ứng dụng, API, schema.

## 3. File đã thêm/sửa

| Đường dẫn | Loại | Vai trò |
| --- | --- | --- |
| docs/QUY-TRINH-VIET-TEST.md | Thêm | Quy trình 8 bước và checklist review |
| docs/NGHIEP-VU-VA-TEST.md | Thêm | Bảng quy tắc, lỗi đã biết, câu hỏi cần chốt |
| src/test/java/com/example/api_booking/business/BusinessTestSupport.java | Thêm | Hàm tạo dữ liệu, đặt phòng, chuyển tiền dùng chung |
| .../business/BookingBusinessTests.java | Thêm | DP-01 đến DP-15 |
| .../business/CancellationBusinessTests.java | Thêm | HUY-01 đến HUY-09 |
| .../business/PaymentBusinessTests.java | Thêm | TT-01 đến TT-12 |
| .../business/StayChangeBusinessTests.java | Thêm | DN-01 đến DN-09 |
| .../business/StaffBusinessTests.java | Thêm | VH-01 đến VH-05 |
| .../business/ConcurrencyBusinessTests.java | Thêm | DT-01 đến DT-07 |
| .github/workflows/ci.yml | Sửa | Bước chạy test nghiệp vụ trên PostgreSQL, database `booking_test` riêng |
| docs/KIEM-THU.md, README.md | Sửa | Cách chạy và liên kết |

## 4. Ảnh hưởng API, dữ liệu và cấu hình

Không áp dụng: chỉ thêm test, tài liệu và một bước CI. Dùng lại các biến `TEST_DB_*` đã có.

## 5. Kiểm tra đã thực hiện

| Kịch bản | Môi trường | Kết quả |
| --- | --- | --- |
| `mvnw verify` | H2 | 364 test: 356 đạt, 8 bỏ qua (7 test đồng thời cần PostgreSQL, 1 là DN-09). Độ phủ 88,7% dòng, 75,4% nhánh |
| `mvnw test "-Dtest=*BusinessTests"` | PostgreSQL 18, cụm tạm trên máy local | 116 lượt: 115 đạt, 1 bỏ qua (DN-09). Gồm 35 lượt đồng thời |
| Cố ý làm sai 8 quy tắc trong code | PostgreSQL 18 | Test của cả 8 quy tắc đều đỏ |
| Bỏ khóa phòng khi đặt | PostgreSQL 18 | DT-01, DT-02 đỏ |
| Bỏ khóa đơn | PostgreSQL 18 | DT-06 đỏ |

- Chưa chạy: workflow CI mới trên GitHub.

## 6. Cách chạy lại

Xem `docs/KIEM-THU.md`, mục "Chạy test nghiệp vụ trên PostgreSQL".

## 7. Giới hạn và việc còn lại

- Sửa lỗi DN-09 rồi bỏ `@Disabled`.
- Chốt bốn câu hỏi trong `docs/NGHIEP-VU-VA-TEST.md`.
- HUY-02 dùng khách sạn nhận phòng lúc 23:59 hôm nay, nên sẽ đỏ nếu chạy đúng phút 23:59 giờ Việt Nam.

## 8. Triển khai, rollback

Không cần triển khai. Rollback: revert các file trên.
