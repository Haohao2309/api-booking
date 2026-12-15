# Booking API — nền tảng backend

Spring Boot 4.1.1, Java target 21, Maven Wrapper, PostgreSQL. Repository frontend: https://github.com/Haohao2309/web-booking.

## Quy chuẩn và tài liệu bàn giao

- [Quy trình phát triển View–Model–Controller](docs/QUY-TRINH-PHAT-TRIEN-CHUC-NANG.md).
- [Hợp đồng response và phân trang](docs/API-CONTRACT.md): quy chuẩn mục tiêu `{success, message, data, status}`; mọi danh sách phân trang server. Runtime hiện chưa chuyển đổi sang hợp đồng này.
- [Mẫu bàn giao chức năng](docs/templates/FEATURE-REPORT.md).
- [Bản ghi đồng bộ quy chuẩn](docs/changes/2026-11-02-quy-chuan-va-tai-lieu-ban-giao.md).

Bắt buộc sau mỗi chức năng/sửa lỗi/refactor/cấu hình/tài liệu: có bản ghi trong `docs/changes/` trước khi bàn giao hoặc gửi PR review. Ghi hành vi đã làm, file thêm/sửa/xóa/đổi tên và lý do, ảnh hưởng, kiểm tra thực tế, giới hạn, cách xác minh và triển khai. PR phải dẫn link tới bản ghi. Không dùng commit message thay thế tài liệu.

## Phạm vi hiện tại

Đã có cấu hình database, session cookie HttpOnly, CSRF, CORS allowlist, rule vai trò, health, validation error handler, kiểm thử và GitHub Actions. Chưa có entity/repository/controller nghiệp vụ đăng nhập, đăng ký, phòng, đặt phòng, hóa đơn hoặc thanh toán. Không có tài khoản mặc định và không cung cấp API giả báo thành công. UserDetailsService hiện từ chối tất cả tài khoản cho tới khi có xác thực qua database.

## Chuẩn bị

- JDK 21 trở lên, tương thích Spring Boot 4.1.1; CI dùng Temurin 21. Máy phát triển hiện có JDK 23 và đã build với release 21. Nếu JAVA_HOME đang trỏ JDK 17/8, đổi về JDK 21+.
- Maven Wrapper đi kèm, không cần cài Maven riêng; lần đầu cần mạng để tải dependency.
- Docker Desktop chạy Linux containers, hoặc PostgreSQL riêng.
- Cổng backend 8080, frontend 5173, database Docker 5433 trên localhost. Cổng 5433 tránh đụng PostgreSQL đang cài trên máy ở 5432.

## Chạy local trên Windows

Trong thư mục có pom.xml:

```powershell
Copy-Item .env.example .env
# Sửa DB_PASSWORD trong .env thành mật khẩu local riêng.
# Chỉ khi JAVA_HOME chưa đúng; thay đường dẫn bằng JDK trên máy:
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-23'
.\scripts\start-local.ps1
```

Script đọc .env như dữ liệu KEY=value (không thực thi nội dung), khởi động PostgreSQL bằng docker compose up -d --wait, rồi chạy Maven. Dùng giá trị không bọc dấu nháy và không thêm comment cuối dòng. .env được gitignore; không commit mật khẩu. Docker Compose tự đọc .env, nhưng Spring Boot không tự đọc file này; script nạp các biến vào process để Spring dùng.

Nếu dùng database riêng: tạo database/user trước, sửa DB_URL/DB_USERNAME/DB_PASSWORD và chạy `./scripts/start-local.ps1 -SkipDatabase`. Không trỏ test hoặc setup vào database production.

Trên Linux/macOS: export các biến DB_URL, DB_USERNAME, DB_PASSWORD (và các tùy chọn cần thiết), chạy `docker compose up -d --wait postgres` nếu dùng Compose, rồi `bash ./mvnw spring-boot:run`. Các lệnh Maven bên dưới dùng `bash ./mvnw` thay `./mvnw.cmd`.

## Dữ liệu test (chỉ database local)

Sau khi backend đã chạy một lần (Flyway lên V17):

```powershell
$env:PGCLIENTENCODING = 'UTF8'
& 'C:\Program Files\PostgreSQL\18\bin\psql.exe' -h localhost -p 5432 -U postgres -d booking -v ON_ERROR_STOP=1 -f scripts/dev/seed-test-data.sql
```

Đổi `booking` theo tên database trong `DB_URL` của `.env`. `PGCLIENTENCODING=UTF8` bắt buộc trên Windows để tiếng Việt không lỗi mã hóa.

- Nạp 30 khách sạn ở 15 thành phố, khoảng 400 phòng, khoảng 5.000 đơn đủ mọi trạng thái, thanh toán, hoàn tiền, 15 đối tác và 66 tài khoản (ADMIN, lễ tân, khách hàng). Mật khẩu và danh sách tài khoản ghi ở đầu file.
- Chạy lại an toàn; xóa bằng `scripts/dev/remove-seed-test-data.sql` (xóa cả đơn bạn tự tạo trên dữ liệu test).
- Không tạo email trong hàng đợi. Một số đơn chờ thanh toán chỉ giữ phòng 2 giờ sau khi nạp.
- `scripts/dev/seed-catalog.sql` là bộ nhỏ cũ (4 khách sạn "[THỬ]"), dùng độc lập.

## Endpoint

Chi tiết request/response ở [docs/API-CONTRACT.md](docs/API-CONTRACT.md). Mọi response dùng envelope `{ success, message, data, status }`; danh sách phân trang server.

| Nhóm | Endpoint | Vai trò |
| --- | --- | --- |
| Nền tảng | GET /api/health, GET /api/auth/csrf (/api/v1/auth/csrf) | Công khai |
| Tài khoản | POST /api/v1/auth/register, login, logout; GET /api/v1/auth/me; POST forgot-password, verify-reset-code, reset-password (cả dưới /api/auth) | Công khai / đã đăng nhập (mục 7) |
| Hồ sơ | GET, PATCH /api/v1/users/me; PUT /api/v1/users/me/password | Đã đăng nhập (mục 8) |
| Catalog | GET /api/v1/hotels, /hotels/{id}, /hotels/{id}/room-types, /room-types/{id}, /destinations, /services, /suggestions, /rooms, /rooms/{id} | Công khai (mục 9–10) |
| Đặt phòng | POST /api/v1/bookings; GET /bookings/me, /bookings/{id}; POST /bookings/{id}/cancel | CUSTOMER, chủ đơn (mục 11) |
| Quầy lễ tân | GET /api/v1/bookings; POST /bookings/{id}/confirm, check-in, check-out | ADMIN, RECEPTIONIST (mục 12) |
| Thanh toán | POST /api/v1/bookings/{id}/payments; GET /api/v1/payments/{id}; POST /api/v1/payments/bank-transfers/webhook | CUSTOMER / webhook có khóa (mục 13) |
| Cổng VNPAY | POST /api/v1/bookings/{id}/payments với `method: VNPAY`; GET /api/v1/payments/vnpay/ipn; GET /api/v1/payments/vnpay/return | CUSTOMER / public có chữ ký VNPAY (mục 18) |
| Đối soát | GET /api/v1/payments, /api/v1/refunds; POST /payments/{id}/confirm, /payments/{id}/refund, /refunds/{id}/complete | Xem: ADMIN, RECEPTIONIST; ghi: ADMIN (mục 14) |
| Quản trị | /api/v1/admin/hotels, room-types, rooms, users, partners | ADMIN (mục 15) |
| Vận hành | GET /api/v1/staff/hotels; GET/PUT /api/v1/housekeeping/rooms; GET/POST /api/v1/bookings/{id}/rooms/{roomId}/options, move | ADMIN, RECEPTIONIST theo khách sạn được phân công (mục 16) |
| Catalog phụ | /api/v1/admin/services, suggestions, amenities, room-types/{id}/amenities, rooms/{id}/images, users/{id}/hotels | ADMIN (mục 16) |
| Đổi ngày, thông báo | GET /api/v1/bookings/{id}/change-quote; POST /api/v1/bookings/{id}/change-dates; /api/v1/notifications/me (+ unread-count, read-all), POST /api/v1/notifications/{id}/read | CUSTOMER chủ đơn; đổi ngày cả nhân viên khách sạn (mục 17) |

Frontend gọi GET /api/auth/csrf với credentials trước mỗi mutation, giữ cookie phiên và gửi token JSON trong X-CSRF-TOKEN. Token gắn với session, không dùng được với session khác. Giữ Spring Security XOR/BREACH handling mặc định; không dùng XSRF-TOKEN cookie đọc bằng JavaScript. CSRF token không phải access token.

CORS chỉ cho các origin trong FRONTEND_ORIGINS, phân cách dấu phẩy. Mặc định http://localhost:5173. Vite frontend proxy /api tới http://localhost:8080. Production nên reverse proxy cùng origin, đặt SESSION_COOKIE_SECURE=true qua HTTPS; xác định lại SameSite nếu triển khai khác site. Không tắt CSRF để xử lý lỗi CORS.

## Phân quyền

- Công khai: health, CSRF, catalog (GET), đăng ký/đăng nhập/quên mật khẩu (vẫn cần CSRF), webhook ngân hàng (khóa riêng, không CSRF).
- CUSTOMER: đặt phòng, đơn của tôi, tạo yêu cầu thanh toán.
- ADMIN/RECEPTIONIST: danh sách đơn, xác nhận/nhận/trả phòng, hủy có lý do, đổi phòng, buồng phòng, xem đối soát. Lễ tân chỉ trong khách sạn được phân công.
- ADMIN: ghi nhận tiền, hoàn tiền và toàn bộ /api/v1/admin/**.
- Các request còn lại yêu cầu đăng nhập.

Các rule trên là hàng rào HTTP; service kiểm tra lại vai trò và chủ sở hữu bản ghi (người khác xem đơn nhận 404). Đăng ký công khai luôn tạo CUSTOMER; không nhận role từ client. Đăng nhập đổi session ID; đăng xuất, khóa tài khoản hoặc đổi vai trò làm phiên cũ hết hiệu lực.

## Database và cấu hình

DB_URL mặc định jdbc:postgresql://localhost:5433/booking; DB_USERNAME mặc định booking; DB_PASSWORD bắt buộc. PORT mặc định 8080. SESSION_COOKIE_SECURE=false chỉ phù hợp local HTTP. Session hết hạn sau 30 phút không hoạt động; HttpOnly và SameSite=Lax.

JPA dùng ddl-auto=validate và open-in-view=false. Hiện chưa có bảng/entity nghiệp vụ, không tự tạo schema bằng Hibernate. Khi thêm model cần migration có version (ví dụ Flyway), unique constraints, transaction/lock để chống đặt trùng và audit log cho nhân viên. Không dùng ddl-auto=create/update trên database thật.

Docker volume booking_postgres giữ dữ liệu khi dừng container. `docker compose stop` dừng PostgreSQL, không xóa volume. Không cần xóa volume để restart; thay POSTGRES_PASSWORD không tự đổi password trong volume đã khởi tạo.

## Kiểm tra và CI

```powershell
.\mvnw.cmd --batch-mode verify
```

Test dùng H2 riêng với PostgreSQL compatibility mode, không cần Docker hoặc DB_PASSWORD. Kiểm tra health không lộ dữ liệu, JSON 401, CSRF round trip/session isolation, CORS allowlist và phân quyền admin/lễ tân/khách bằng controller chỉ tồn tại trong test. H2 không thay thế kiểm thử PostgreSQL về SQL/transaction.

GitHub Actions chạy verify trên Java 21; sau đó chạy jar thật với PostgreSQL 17 service và chờ /api/health UP. GitHub Actions không publish/deploy ứng dụng.

Tài liệu tham chiếu: https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html (CSRF endpoint và SPA), https://docs.spring.io/spring-boot/system-requirements.html.
