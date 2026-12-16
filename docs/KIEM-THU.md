# Kiểm thử

Cách viết test: [QUY-TRINH-VIET-TEST.md](QUY-TRINH-VIET-TEST.md). Quy tắc nghiệp vụ và test tương ứng: [NGHIEP-VU-VA-TEST.md](NGHIEP-VU-VA-TEST.md).

## Các lớp kiểm thử

| Lớp | Ở đâu | Kiểm tra gì |
| --- | --- | --- |
| Unit test | `src/test/java/.../service/*Test.java`, `common/api/PageQueryTest.java` | Quy tắc nghiệp vụ từng lớp; repository và mail dùng Mockito, không cần database |
| Test nghiệp vụ | `src/test/java/.../business/*BusinessTests.java` | Quy tắc trong `NGHIEP-VU-VA-TEST.md`, gọi qua API; chạy được trên H2 và PostgreSQL |
| Đồng thời | `business/ConcurrencyBusinessTests.java` | Nhiều người thao tác cùng lúc; chỉ chạy trên PostgreSQL, trên H2 tự bỏ qua |
| Test API | `src/test/java/.../*Tests.java` | Request HTTP qua đủ bảo mật, validation, service và database H2 |
| Phân quyền | `PermissionMatrixTests.java` | Mọi API `/api/v1` với khách vãng lai và 3 vai trò: ai được gọi, ai nhận 401/403 |
| Postman | `postman/` | Luồng thật trên server đang chạy với PostgreSQL |
| Kiểm thử tải | `tests/load/catalog.js` | Thời gian phản hồi của catalog khi nhiều người xem cùng lúc |

**Thêm API mới:** khai báo quyền của API đó trong bảng của `PermissionMatrixTests` (API dưới `/api/v1/admin` tự tính là chỉ ADMIN). Nếu quên, test `everyEndpointIsListed` sẽ báo lỗi.

Đặt tên unit test theo `phươngThức_điềuKiện_kếtQuả`, ví dụ `setRole_lastAdmin_isRefused`.

## Chạy test và xem độ phủ

```powershell
.\mvnw.cmd --batch-mode verify
```

Báo cáo độ phủ: mở `target/site/jacoco/index.html`. Lệnh thất bại nếu độ phủ dưới 80% dòng hoặc 65% nhánh.

Chỉ chạy một lớp test:

```powershell
.\mvnw.cmd --batch-mode test "-Dtest=PaymentRulesTest"
```

## Chạy test nghiệp vụ trên PostgreSQL

Cần một database **trống, chỉ dùng để test**. Không trỏ vào database đang dùng để phát triển: test tạo tài khoản, khách sạn và đơn rồi để lại. Mỗi lần chạy nên xóa và tạo lại database.

```powershell
createdb -h localhost -U postgres booking_test
$env:TEST_DB_URL = "jdbc:postgresql://localhost:5432/booking_test"
$env:TEST_DB_DRIVER = "org.postgresql.Driver"
$env:TEST_DB_USERNAME = "postgres"
$env:TEST_DB_PASSWORD = "<mật khẩu của bạn>"
.\mvnw.cmd --batch-mode test "-Dtest=*BusinessTests"
Remove-Item Env:TEST_DB_*
```

`createdb` nằm trong thư mục `bin` của PostgreSQL. Lệnh cuối gỡ các biến để lần chạy `verify` sau quay lại H2.

## Swagger

Đặt `API_DOCS_ENABLED=true` trong `.env`, chạy backend rồi mở http://localhost:8080/swagger-ui.html. Mặc định tắt; để `false` trên server thật. Cách lấy CSRF và đăng nhập ghi ngay đầu trang. Swagger mô tả request; cấu trúc `data` trả về xem ở `docs/API-CONTRACT.md`.

## Postman

1. Nạp dữ liệu thử vào database local: `scripts/dev/seed-catalog.sql` (cách chạy ghi đầu file). Bộ request cần ít nhất một khách sạn còn phòng.
2. Trong Postman: **Import** hai file trong `postman/`, chọn environment **Web Booking - Local**.
3. Muốn chạy phần quản trị thì điền `adminEmail`, `adminPassword` trong environment trên máy mình. Để trống thì phần này được bỏ qua. Không commit mật khẩu.
4. Bấm **Run collection**. Cần chạy cả bộ theo thứ tự vì request sau dùng dữ liệu của request trước.

Hoặc chạy bằng dòng lệnh:

```powershell
npx --yes newman@6.2.3 run postman/web-booking-api.postman_collection.json -e postman/local.postman_environment.json
```

Mỗi lần chạy tạo một tài khoản khách `postman-...@example.test` và một đơn đã hủy; phần quản trị tạo thêm một tiện ích đang ẩn. Chỉ chạy trên database local hoặc database thử.

## Kiểm thử tải

Cài [k6](https://k6.io/docs), chạy backend rồi:

```powershell
k6 run tests/load/catalog.js
```

Mặc định 50 người dùng ảo trong 30 giây. Đạt khi lỗi dưới 1% và 95% request dưới 500 ms.

## CI

`.github/workflows/ci.yml` chạy khi có PR hoặc push vào `main`: `mvnw verify`, lưu báo cáo độ phủ (mục **Artifacts** của lần chạy), chạy test nghiệp vụ và đồng thời trên PostgreSQL (database `booking_test` riêng), khởi động backend với PostgreSQL rồi chạy cả bộ Postman. Tài khoản admin trong CI do `scripts/ci/api-test-admin.sql` tạo trên database tạm.
