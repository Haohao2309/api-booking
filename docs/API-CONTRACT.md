# Quy chuẩn response và phân trang

Quy chuẩn được chốt ngày 02/11/2026 cho `web-booking` và `api-booking`. Thay thế đề xuất response trực tiếp trước đây.

**Trạng thái:** đây là hợp đồng mục tiêu. Runtime hiện tại chưa được chuyển sang envelope; Axios vẫn unwrap JSON trực tiếp, backend nền tảng trả health/CSRF và lỗi theo cấu trúc cũ. Phải cập nhật backend, frontend, kiểm thử và CI smoke test đồng bộ trước khi sử dụng hợp đồng này. Tài liệu không có nghĩa các API nghiệp vụ đã được triển khai.

## 1. Envelope bắt buộc

Mọi response JSON của API ứng dụng có đúng bốn field ở cấp ngoài:

```json
{
  "success": true,
  "message": "Lấy thông tin phòng thành công.",
  "data": {
    "id": 12,
    "name": "Phòng Deluxe"
  },
  "status": 200
}
```

| Field | Kiểu và quy tắc |
| --- | --- |
| success | Boolean. true với HTTP 2xx; false với HTTP 4xx/5xx |
| message | String có nội dung, phù hợp cho người dùng. Không dùng làm mã để điều khiển logic |
| data | DTO kết quả, DTO trang, đối tượng lỗi hoặc null. Luôn có field này |
| status | Integer trùng chính xác HTTP status thực tế; không phải trạng thái nghiệp vụ hoặc chuỗi "OK" |

- HTTP status vẫn là tín hiệu chuẩn cho Axios, browser, proxy và monitoring. Không trả HTTP 200 cho lỗi rồi chỉ ghi status: 400 trong body.
- Trạng thái nghiệp vụ như PENDING/CANCELLED nằm trong `data.status`; không đặt vào field `status` ngoài cùng.
- Không thêm `data.data` do bọc hai lần. Backend không trả trực tiếp entity JPA.
- Field mở rộng thuộc DTO trong data, giữ envelope ổn định.
- Response tải file/stream, HEAD, CORS OPTIONS hoặc response do hạ tầng/proxy tạo không phải JSON ứng dụng nên không bọc JSON một cách cưỡng ép. Frontend vẫn phải xử lý trường hợp lỗi mạng/non-JSON.

## 2. Thành công

### Chi tiết hoặc cập nhật: HTTP 200

`data` chứa DTO sau khi server xác nhận. Khi cập nhật booking, trả trạng thái/giá trị mới nhất từ server.

### Tạo mới: HTTP 201

```json
{
  "success": true,
  "message": "Tạo phòng thành công.",
  "data": { "id": 12, "name": "Phòng Deluxe" },
  "status": 201
}
```

Thêm header Location trỏ tài nguyên mới khi phù hợp.

### Thành công không có dữ liệu: HTTP 200

```json
{
  "success": true,
  "message": "Đăng xuất thành công.",
  "data": null,
  "status": 200
}
```

Áp dụng cho logout hoặc xóa không cần trả đối tượng. Không dùng 204 cho endpoint JSON ứng dụng theo quy chuẩn này, vì 204 không được có response body.

## 3. Lỗi

```json
{
  "success": false,
  "message": "Thông tin phòng không hợp lệ.",
  "data": {
    "code": "VALIDATION_ERROR",
    "fieldErrors": {
      "capacity": "Sức chứa phải lớn hơn 0.",
      "pricePerNight": "Giá phòng không được âm."
    }
  },
  "status": 400
}
```

Quy ước data khi lỗi:

- `code`: string ổn định, bắt buộc; client xử lý theo code thay vì so sánh message.
- `fieldErrors`: object chỉ thêm khi có lỗi field; key khớp request DTO. Quy ước một thông báo ưu tiên cho mỗi field.
- `traceId`: string tùy chọn để đối chiếu log; chỉ trả khi server thực sự có mã tương ứng, không tạo giá trị minh họa trong runtime.
- Lỗi nghiệp vụ không gắn field có thể chỉ có code; không trả stack trace, SQL, password hash hoặc token.

Ví dụ xung đột, HTTP 409:

```json
{
  "success": false,
  "message": "Phòng không còn trống trong khoảng ngày đã chọn.",
  "data": { "code": "ROOM_NOT_AVAILABLE" },
  "status": 409
}
```

| HTTP status | Ý nghĩa | Ví dụ code |
| --- | --- | --- |
| 400 | JSON, tham số hoặc validation không hợp lệ | INVALID_REQUEST, VALIDATION_ERROR, INVALID_PAGINATION |
| 401 | Chưa đăng nhập/phiên không hợp lệ | AUTHENTICATION_REQUIRED |
| 403 | Không đủ quyền hoặc CSRF không hợp lệ | ACCESS_DENIED, CSRF_INVALID |
| 404 | Tài nguyên không tồn tại/không được phép tiết lộ | RESOURCE_NOT_FOUND |
| 405 | Method không được hỗ trợ | METHOD_NOT_ALLOWED |
| 409 | Xung đột dữ liệu hoặc trạng thái | ROOM_NOT_AVAILABLE, BOOKING_STATE_CONFLICT |
| 415 | Content type không được hỗ trợ | UNSUPPORTED_MEDIA_TYPE |
| 429 | Bị giới hạn tần suất khi cơ chế này có triển khai | RATE_LIMITED |
| 500 | Lỗi hệ thống ngoài dự kiến | INTERNAL_ERROR |
| 503 | Dịch vụ chưa sẵn sàng | SERVICE_UNAVAILABLE |

Ở giai đoạn này thống nhất 400 cho validation, không trộn 400 và 422 giữa các endpoint. Security filter cũng phải trả envelope cho lỗi xác thực/quyền/CSRF; exception handler của controller không tự bao phủ lỗi ở filter. Lỗi CORS preflight bị từ chối không được hiểu là request nghiệp vụ hợp lệ và không cần body JSON cho browser.

## 4. Mọi endpoint danh sách phải phân trang phía server

Áp dụng cho danh sách phòng, booking, tài khoản, loại phòng, tiện nghi, dịch vụ, log và các collection nghiệp vụ khác, kể cả danh mục dùng để chọn trong form.

Ví dụ:

```http
GET /api/rooms?page=0&size=20&sort=name,asc
```

| Tham số | Quy định |
| --- | --- |
| page | Integer >= 0; bắt đầu từ 0; mặc định 0 |
| size | Integer từ 1 đến 100; mặc định 20 |
| sort | Field và asc/desc theo allowlist riêng của endpoint. Nếu thiếu, mặc định id,asc |
| filter | Theo contract endpoint, ví dụ status/checkIn/checkOut/guests; validate và áp dụng trên server |

- Sai kiểu, page âm, size ngoài khoảng, sort field/direction không cho phép: trả 400, không âm thầm đổi giá trị.
- Khi sort theo field không unique, thêm id làm tiêu chí cuối để ổn định thứ tự. Chốt rõ trường ID nếu đối tượng dùng khóa khác.
- Kiểm tra quyền và giới hạn phạm vi dữ liệu, áp dụng filter/sort, rồi mới phân trang. totalItems cũng phải tính trong phạm vi người dùng được xem.
- Không lấy toàn bộ bản ghi vào Java/React rồi cắt mảng để gọi là phân trang server.
- Không thêm endpoint `get-all` không giới hạn để bỏ qua quy chuẩn. Dropdown dùng tìm kiếm/phân trang hoặc tải thêm khi cần.
- Export hàng loạt phải là use case riêng có quyền, giới hạn và thiết kế stream/job phù hợp; không dùng size cực lớn của API danh sách.

### Response danh sách, HTTP 200

```json
{
  "success": true,
  "message": "Lấy danh sách phòng thành công.",
  "data": {
    "items": [
      { "id": 12, "name": "Phòng Deluxe" },
      { "id": 18, "name": "Phòng Family" }
    ],
    "page": 0,
    "size": 2,
    "totalItems": 5,
    "totalPages": 3
  },
  "status": 200
}
```

- `items`: array DTO, không null.
- `page`: trang được yêu cầu; UI có thể hiển thị page + 1 cho người dùng.
- `size`: kích thước trang đã yêu cầu, không phải số phần tử thực tế trong items.
- `totalItems`: tổng số bản ghi khớp quyền/filter.
- `totalPages`: ceil(totalItems / size); bằng 0 nếu totalItems = 0.
- Không trả nguyên cấu trúc nội bộ Spring Page; map sang DTO trang ổn định ở trên.

### Không có kết quả

```json
{
  "success": true,
  "message": "Không có phòng phù hợp.",
  "data": {
    "items": [],
    "page": 0,
    "size": 20,
    "totalItems": 0,
    "totalPages": 0
  },
  "status": 200
}
```

page hợp lệ nhưng vượt trang cuối: vẫn trả 200, items rỗng, giữ totalItems/totalPages thật và page được yêu cầu. Không trả 404. Sau khi xóa bản ghi cuối trang, View có thể chuyển về trang cuối hợp lệ rồi fetch lại.

Offset pagination không đảm bảo một snapshot bất biến nếu người khác đồng thời thêm/xóa dữ liệu. Use case cần snapshot/export chính xác phải có thiết kế riêng; sort ổn định chỉ giải quyết thứ tự khi dữ liệu không đổi.

## 5. Trách nhiệm mỗi tầng khi triển khai

### Backend

1. Tạo DTO dùng chung `ApiResponse<T>` gồm bốn field, và `PageResponse<T>` gồm metadata trang.
2. Controller/response helper đặt HTTP status và body status từ cùng một giá trị.
3. DTO của service chứa dữ liệu nghiệp vụ; không bắt service xử lý HttpServletResponse.
4. Dùng một chiến lược wrap rõ ràng; không vừa wrap thủ công vừa wrap tự động gây lồng envelope.
5. Exception handler và security handlers trả cùng cấu trúc lỗi.
6. Validate page/size/sort trước khi query; repository phân trang và count đúng phạm vi/filter.
7. Áp dụng envelope cho CSRF. Với health đang dùng Actuator, cần adapter/controller hoặc cách mapping được kiểm thử để giữ HTTP 503 khi DOWN và trả health status trong data.status.
8. Không bọc byte/file/stream, HEAD hoặc OPTIONS thành JSON.

### Frontend

1. API client kiểm tra envelope hợp lệ; status body phải khớp HTTP status.
2. Interceptor thành công trả `body.data` cho các adapter/page, do đó component không phải đọc nhiều cấp data.
3. Lỗi giữ HTTP status cùng message và data.code/fieldErrors để UI xử lý.
4. CSRF client đọc token từ data sau unwrap; không đọc body.headerName theo contract cũ.
5. Mọi list request gửi page/size và filter/sort cần thiết; UI render metadata server, không tự tính tổng từ một trang.
6. Có chuyển trang, chọn kích thước trang phù hợp và trạng thái loading/error/empty.
7. Khi đổi filter/sort/size, reset page về 0; bỏ qua request cũ.
8. Khi lọc trạng thái booking phải gửi filter lên server; lọc riêng items của trang hiện tại sẽ cho kết quả/tổng sai.

## 6. Kiểm thử và chuyển đổi hợp đồng

- Kiểm thử success/message/data/status tồn tại, đúng kiểu; body status = HTTP status.
- Kiểm thử tạo 201, thao tác không dữ liệu 200/null, các lỗi controller/security và trường hợp không được bọc hai lần.
- Kiểm thử trang đầu/cuối/rỗng/vượt cuối, default, giá trị không hợp lệ, sort ổn định và total theo quyền/filter.
- Kiểm thử client unwrap, lỗi envelope, CSRF mới, thay bộ lọc và phản hồi đến sai thứ tự.
- Update smoke test health/CI: đọc data.status = UP, đồng thời vẫn kiểm tra HTTP 200; DOWN phải giữ HTTP 503.
- Đây là thay đổi phá tương thích. Backend và frontend phải được triển khai theo kế hoạch phối hợp, hoặc có lớp tương thích/version tạm thời được xác định rõ.
- Không để tài liệu ghi đã hoàn tất chuyển đổi khi runtime còn dùng contract cũ.

## 7. Quên mật khẩu (21/11/2026)

Ba endpoint công khai, mỗi endpoint có ở cả `/api/auth/...` và `/api/v1/auth/...`. Vẫn phải gửi CSRF như login/register. Response dùng envelope; thành công trả `data: null`.

| Method/path | Body | Kết quả |
| --- | --- | --- |
| POST /forgot-password | `{email}` | Luôn trả 200 cùng một message, kể cả khi email không tồn tại hoặc tài khoản bị khóa. Gửi lại trong vòng 60 giây vẫn trả 200 nhưng không phát mã mới |
| POST /verify-reset-code | `{email, code}` | 200 nếu mã đúng; sai/hết hạn/đã dùng/bị khóa trả 400 `INVALID_RESET_CODE` |
| POST /reset-password | `{email, code, newPassword, confirmPassword}` | 200 và mọi phiên cũ bị đăng xuất. Mật khẩu 8–72 ký tự, tối đa 72 byte UTF-8, confirm phải khớp (sai trả 400) |

- Mã gồm 6 chữ số, hiệu lực 10 phút, dùng một lần. Sai 5 lần thì mã bị khóa, phải yêu cầu mã mới. Mã mới vô hiệu hóa mã cũ.
- `INVALID_RESET_CODE` dùng chung cho mọi trường hợp để không lộ email nào đã đăng ký. `code` sai định dạng (không đủ 6 chữ số) trả `VALIDATION_ERROR` kèm `fieldErrors.code`.
- `verify-reset-code` chỉ để UI kiểm tra trước. `reset-password` kiểm tra lại mã và đếm lần sai giống hệt.

### Giới hạn đăng nhập sai (16/12/2026)

`POST /auth/login` (cả `/api/auth` và `/api/v1/auth`): sau 5 lần sai cho cùng email từ cùng địa chỉ IP trong 15 phút, trả 429 `TOO_MANY_LOGIN_ATTEMPTS` kèm header `Retry-After` (giây), kể cả khi mật khẩu đúng. Hết 15 phút tính từ lần đầu thì thử lại được; đăng nhập đúng sẽ xóa số đếm. Email chưa đăng ký bị giới hạn giống hệt. Đổi bằng `LOGIN_MAX_ATTEMPTS`, `LOGIN_WINDOW_MINUTES`.

## 8. Tài khoản của tôi (22/11/2026)

Cần đăng nhập (mọi vai trò). PATCH/PUT gửi CSRF. Response dùng envelope.

| Method/path | Body | Kết quả |
| --- | --- | --- |
| GET /api/v1/users/me | – | 200 `{id,email,name,fullName,role,roles,status,phone}`; chưa đăng nhập trả 401 |
| PATCH /api/v1/users/me | `{fullName?, phone?}` | 200 kèm hồ sơ mới. Field không gửi giữ nguyên; `phone: null` xóa số; `fullName` rỗng/blank hoặc body `{}` trả 400; `phone` gồm 8–15 chữ số, có thể có `+` ở đầu (sai trả 400 kèm `fieldErrors.phone`); số đã thuộc tài khoản khác trả 409 `DATA_CONFLICT`. Không đổi email/role qua API này |
| PUT /api/v1/users/me/password | `{oldPassword, newPassword, confirmNewPassword}` | 200 `data: null`. Mật khẩu cũ sai hoặc xác nhận không khớp trả 400; `newPassword` 8–72 ký tự, tối đa 72 byte UTF-8. Thành công thì mọi phiên, kể cả phiên hiện tại, bị đăng xuất ở request kế tiếp: client phải đăng nhập lại |

## 9. Catalog công khai (22/11/2026)

Không cần đăng nhập, chỉ đọc. Mọi danh sách phân trang ở server (`page` từ 0, `size` 1–100) và trả `{items,page,size,totalItems,totalPages}`.

| Method/path | Query | Kết quả |
| --- | --- | --- |
| GET /api/v1/rooms | `checkIn`, `checkOut` (YYYY-MM-DD, gửi cùng nhau, từ hôm nay, 1–365 đêm), `guests` 1–100, `hotelId`, `roomTypeId`, `minPrice`, `maxPrice`, `sort` ∈ `id,name,code,price` + `asc/desc` | Phòng không bị khóa, thuộc loại phòng đang bán. Có ngày thì chỉ trả phòng trống cho mọi đêm trong `[checkIn, checkOut)`. Giá/sức chứa lấy từ loại phòng. Danh sách không kèm ảnh/tiện ích |
| GET /api/v1/rooms/{id} | – | Chi tiết gồm `images`, `amenities`, `hotelId`, `roomTypeId`; phòng bị khóa hoặc không tồn tại trả 404 |
| GET /api/v1/services | `hotelId`, `sort` ∈ `id,name,unit_price` | Dịch vụ đang bán: `{id,hotelId,name,description,unitPrice,unit,imageUrl}` |
| GET /api/v1/suggestions | `hotelId`, `sort` ∈ `id,name,category` | Địa điểm gợi ý đang hoạt động: `{id,hotelId,name,category,description,address,latitude,longitude,imageUrl}` |

- Tham số sai (thiếu một trong hai ngày, ngày quá khứ, `minPrice > maxPrice`, `size` ngoài khoảng, sort ngoài danh sách, sai kiểu) trả 400.
- Kết quả tìm phòng chỉ để tham khảo; server kiểm tra lại khi tạo đơn.
- `status` của phòng (`AVAILABLE`/`BOOKED`) là trạng thái hôm nay, không thay cho kết quả tìm theo ngày.

## 10. Khách sạn, loại phòng và điểm đến (28/11/2026, cập nhật 01/12/2026: nhiều khách sạn)

Hệ thống bán **nhiều khách sạn**. Khách tìm khách sạn theo điểm đến và kỳ lưu trú, chọn khách sạn, rồi chọn loại phòng. Không cần đăng nhập, chỉ đọc. Danh sách phân trang ở server.

| Method/path | Query | Kết quả |
| --- | --- | --- |
| GET /api/v1/hotels | `destination` (≤ 100 ký tự, khớp thành phố, tên hoặc địa chỉ, không phân biệt hoa thường), `checkIn`, `checkOut` (gửi cùng nhau, từ hôm nay, 1–365 đêm), `guests` 1–100, `rooms` 1–10 (mặc định 1), `minPrice`, `maxPrice`, `sort` ∈ `id,name,price` + `asc/desc` (mặc định `price,asc`), `page`, `size` | `{id,name,address,city,checkInTime,checkOutTime,roomTypeCount,matchingRoomTypes,minPrice,coverImage}`. Chỉ trả khách sạn có ít nhất một loại phòng đang bán phù hợp tiêu chí. `minPrice` là giá thấp nhất trong các loại phù hợp; `matchingRoomTypes` là số loại phù hợp |
| GET /api/v1/hotels/{id} | – | `{id,name,address,city,contactEmail,phone,latitude,longitude,timezone,checkInTime,checkOutTime,cancellationPolicy,roomTypeCount,minPrice,coverImage,amenities[]}`. Không tồn tại trả 404 |
| GET /api/v1/hotels/{id}/room-types | Như `/hotels` trừ `destination`; `sort` ∈ `id,name,price,capacity` | Loại phòng đang bán của khách sạn: `{id,hotelId,name,description,capacity,price,totalRooms,availableRooms,coverImage,amenities[]}`. Chỉ trả loại còn ít nhất `rooms` phòng bán được và `capacity × rooms ≥ guests`. Khách sạn không tồn tại trả 404 |
| GET /api/v1/room-types/{id} | `checkIn`, `checkOut` (tùy chọn) | `{id,hotelId,hotelName,name,description,capacity,price,totalRooms,availableRooms,images[],amenities[]}`. Loại ngừng bán trả 404 |
| GET /api/v1/destinations | `page`, `size` (mặc định 12) | `{city,hotelCount,minPrice}`: thành phố có khách sạn đang bán, nhiều khách sạn trước |

- `totalRooms`: số phòng không bị khóa của loại. `availableRooms`: số phòng trong đó còn trống cho **mọi đêm** của `[checkIn, checkOut)`; khi không gửi ngày thì bằng `totalRooms`.
- `price`/`minPrice` là giá mỗi phòng mỗi đêm. Server tính lại tiền khi tạo đơn.
- `coverImage` của khách sạn là ảnh đầu tiên của loại phòng rẻ nhất có ảnh; có thể `null`.
- `destination` so khớp theo `lower()` của PostgreSQL: database phải dùng locale Unicode (UTF-8/ICU), không dùng locale `C`. Chưa hỗ trợ tìm không dấu ("Da Nang").
- Dịch vụ và điểm đến gần của một khách sạn: `GET /api/v1/services?hotelId=`, `GET /api/v1/suggestions?hotelId=` (mục 9).
- `GET /api/v1/rooms` (mục 9) vẫn giữ để tương thích; giao diện khách dùng `hotels` và `room-types`.
- Đã bỏ `GET /api/v1/hotel`, `GET /api/v1/room-types` (bản một khách sạn, chưa phát hành) và biến `APP_HOTEL_ID`.

## 11. Đặt phòng — khách hàng (04/12/2026)

Đặt theo **loại phòng**: khách chọn loại phòng, kỳ lưu trú `[checkIn, checkOut)`, số khách, số phòng và dịch vụ. Server chọn phòng cụ thể, tính toàn bộ tiền và giữ phòng. Client không gửi giá, trạng thái hay userId.

Trạng thái đơn: `PENDING` (đang giữ phòng, chờ thanh toán hoặc khách sạn xác nhận) → `CONFIRMED` → `CHECKED_IN` → `COMPLETED` (đã trả phòng); `CANCELLED`; `EXPIRED` (hết thời gian giữ phòng mà chưa thanh toán, xem mục 13). Đơn `PENDING`, `CONFIRMED`, `CHECKED_IN` chiếm phòng.

### POST /api/v1/bookings — CUSTOMER

Header bắt buộc `Idempotency-Key` (8–100 ký tự `A-Z a-z 0-9 - _`), cần CSRF.

```json
{
  "roomTypeId": 12,
  "checkIn": "2026-12-20",
  "checkOut": "2026-12-22",
  "guests": 2,
  "rooms": 1,
  "services": [{ "serviceId": 5, "quantity": 2 }],
  "note": "Phòng tầng cao nếu có"
}
```

- `rooms` 1–10; `guests` từ `rooms` đến `sức chứa × rooms`; kỳ lưu trú 1–30 đêm, nhận phòng từ hôm nay theo múi giờ khách sạn; dịch vụ phải thuộc khách sạn của loại phòng và đang mở bán, không trùng; `quantity` 0,01–1000; `note` ≤ 500 ký tự.
- Giá: `giá loại phòng × số đêm × số phòng + Σ(đơn giá dịch vụ × số lượng)`. Giá được chốt vào đơn.
- 201 khi tạo mới; 200 trả lại đúng đơn cũ nếu cùng khách gửi lại cùng `Idempotency-Key`.
- Lỗi: 400 `INVALID_REQUEST`/`VALIDATION_ERROR`; 404 `ROOM_TYPE_NOT_FOUND`; 409 `ROOM_NOT_AVAILABLE` (không đủ phòng trống cho cả kỳ); 409 `STATE_CONFLICT` khi cùng khóa đang được xử lý song song.
- Đồng thời: khóa các phòng của loại phòng theo thứ tự id rồi kiểm tra lại; `room_inventory` unique `(room_id, stay_date)` chặn lần cuối.

### Dữ liệu đơn (`data`)

```json
{
  "booking": {
    "id": 31, "code": "WBO261204-7K3QXM", "status": "PENDING",
    "hotelId": 1, "hotelName": "An Hòa Hotel", "roomTypeId": 12, "roomTypeName": "Deluxe",
    "rooms": 1, "checkIn": "2026-12-20", "checkOut": "2026-12-22", "nights": 2, "guests": 2,
    "totalPrice": 2300000.00, "currency": "VND",
    "customerName": "Nguyễn An", "customerEmail": "an@example.com", "createdAt": "…"
  },
  "pricePerNight": 1000000.00, "note": null,
  "cancellationPolicy": "FULL_REFUND_24H_V1", "arrivalAt": "…", "freeCancelUntil": "…", "timezone": "Asia/Ho_Chi_Minh",
  "confirmedAt": null, "checkedInAt": null, "checkedOutAt": null, "cancelledAt": null, "cancellationReason": null,
  "rooms": [{ "label": "R201 · Phòng 201", "pricePerNight": 1000000.00, "nights": 2, "subtotal": 2000000.00 }],
  "services": [{ "serviceId": 5, "name": "Bữa sáng", "unit": "suất", "quantity": 2, "unitPrice": 150000.00, "subtotal": 300000.00 }],
  "roomsTotal": 2000000.00, "servicesTotal": 300000.00,
  "actions": ["CANCEL"]
}
```

`actions` là thao tác người xem được làm lúc này (gợi ý cho giao diện); server vẫn kiểm tra lại khi nhận thao tác.

### GET /api/v1/bookings/me — CUSTOMER

Query: `page` (0), `size` (10, tối đa 100), `sort` `createdAt|checkIn|id,asc|desc` (mặc định `createdAt,desc`), `status` tùy chọn. Trả trang `booking` tóm tắt (như khối `booking` ở trên).

### GET /api/v1/bookings/{id} — đã đăng nhập

Chủ đơn hoặc nhân viên (ADMIN, RECEPTIONIST). Người khác nhận 404 `BOOKING_NOT_FOUND` để không lộ đơn tồn tại.

### POST /api/v1/bookings/{id}/cancel — chủ đơn

Body tùy chọn `{ "reason": "…" }` (≤ 500). Cho phép khi đơn `PENDING`/`CONFIRMED` và chưa tới giờ nhận phòng. Trả đơn sau khi hủy; giải phóng phòng ngay. 409 `STATE_CONFLICT` nếu trạng thái không cho phép hoặc đã đổi. Từ 05/12/2026: đơn đã thanh toán chỉ tự hủy được trước `freeCancelUntil`; hủy sẽ mở hoàn tiền (mục 13).
## 12. Vận hành đơn — lễ tân và quản trị (04/12/2026)

Vai trò `ADMIN` và `RECEPTIONIST`. Hiện chưa có phân công nhân viên theo khách sạn: nhân viên thấy đơn của mọi khách sạn (lọc bằng `hotelId`).

### GET /api/v1/bookings

Query: `page` (0), `size` (20, tối đa 100), `sort` `checkIn|createdAt|id,asc|desc` (mặc định `checkIn,asc`), `status`, `hotelId`, `q` (mã đơn hoặc email khách, khớp đủ, không phân biệt hoa thường). Trả trang tóm tắt đơn như mục 11. 403 với CUSTOMER.

### Thao tác trạng thái (không có body, cần CSRF)

| Endpoint | Từ → sang | Điều kiện | Phòng |
| --- | --- | --- | --- |
| `POST /api/v1/bookings/{id}/confirm` | `PENDING` → `CONFIRMED` | — | `HELD` → `BOOKED` |
| `POST /api/v1/bookings/{id}/check-in` | `CONFIRMED` → `CHECKED_IN` | Ngày theo múi giờ khách sạn trong `[checkIn, checkOut)` | Giữ nguyên |
| `POST /api/v1/bookings/{id}/check-out` | `CHECKED_IN` → `COMPLETED` | — | Giải phóng các đêm từ hôm nay (trả phòng sớm) |
| `POST /api/v1/bookings/{id}/cancel` | `PENDING`/`CONFIRMED` → `CANCELLED` | Nhân viên bắt buộc `reason`; không giới hạn giờ | Giải phóng toàn bộ |

Mỗi thao tác trả đơn sau khi đổi (như mục 11, `actions` của nhân viên gồm `CONFIRM`, `CHECK_IN`, `CHECK_OUT`, `CANCEL`). 409 `STATE_CONFLICT` khi trạng thái không cho phép hoặc người khác vừa đổi (đơn bị khóa `FOR UPDATE` và cập nhật có điều kiện trạng thái). Ghi `audit_events`: `BOOKING_CONFIRMED`, `BOOKING_CHECKED_IN`, `BOOKING_CHECKED_OUT`, `BOOKING_CANCELLED_BY_STAFF`.

## 13. Thanh toán chuyển khoản VietQR, giữ phòng có hạn, hoàn tiền, email — khách hàng (05/12/2026)

- Đơn mới `PENDING` giữ phòng `BOOKING_HOLD_MINUTES` phút (mặc định 15). Hết hạn mà chưa có tiền: đơn chuyển `EXPIRED`, phòng mở bán lại, yêu cầu thanh toán đang mở chuyển `EXPIRED`. Job chạy mỗi 30 giây; phòng hết hạn giữ được tính là trống ngay cả trước khi job chạy.
- Thanh toán bằng chuyển khoản VietQR vào tài khoản trong biến môi trường `PAYMENT_*`. Chưa cấu hình tài khoản thì `onlinePaymentAvailable=false` và tạo yêu cầu trả 503 `PAYMENT_UNAVAILABLE`.
- Tiền chỉ được ghi nhận từ webhook ngân hàng (hoặc ADMIN ghi tay, mục 14), không bao giờ từ trình duyệt. Khoản tiền đúng số và đơn còn giữ phòng: thanh toán `PAID`, đơn `PENDING` → `CONFIRMED`, phòng `HELD` → `BOOKED`.

### Khối `payment` trong dữ liệu đơn (mục 11)

```json
"payment": {
  "holdExpiresAt": "2026-12-05T03:15:00Z", "onlinePaymentAvailable": true,
  "depositAmount": 870000, "paidAmount": 0, "dueAmount": 2900000, "refundAmount": 0,
  "payments": [{ "id": 7, "reference": "WBOTT7K3QXM2A", "option": "FULL", "amount": 2900000.00,
    "status": "PENDING", "reviewReason": null, "expiresAt": "…", "paidAt": null, "createdAt": "…" }],
  "refunds": [{ "id": 3, "paymentId": 7, "amount": 2900000.00, "status": "PENDING",
    "reason": "Hủy đơn: Đổi kế hoạch", "reference": null, "createdAt": "…", "refundedAt": null }]
}
```

- `depositAmount` = 30% tổng tiền, làm tròn tới 1.000 ₫. `paidAmount` chỉ tính khoản đã áp vào đơn. `dueAmount` là phần còn phải trả (0 khi đơn hủy/hết hạn). `holdExpiresAt` chỉ có khi đơn `PENDING`.
- `actions` của chủ đơn có thêm `PAY` khi đơn `PENDING`, còn hạn giữ và chưa trả đồng nào. `CANCEL` không xuất hiện khi đơn đã thanh toán mà quá `freeCancelUntil`.
- Trạng thái thanh toán: `PENDING` (chờ chuyển khoản), `PAID`, `EXPIRED`. `reviewReason`: `AMOUNT_MISMATCH` (chuyển sai số tiền, vẫn chờ), `LATE_PAYMENT` (tiền tới sau khi đơn hết hạn/hủy hoặc phòng đã bán cho người khác), `OVERPAID` (tiền vượt tổng đơn). Hai lý do sau: tiền không áp vào đơn, nhân viên hoàn lại (mục 14).
- Trạng thái hoàn tiền: `PENDING` (khách sạn đang chuyển trả), `REFUNDED`, `FAILED`.

### POST /api/v1/bookings/{id}/payments — CUSTOMER, chủ đơn

Header `Idempotency-Key` (như mục 11), cần CSRF. Body `{ "option": "FULL" | "DEPOSIT" }`. Số tiền do server tính.

- 201 tạo yêu cầu mới; 200 trả lại yêu cầu cũ khi gửi lại cùng khóa.
- 400 option sai/khóa sai; 404 không phải chủ đơn; 403 với nhân viên; 409 `STATE_CONFLICT` khi đơn không còn chờ thanh toán/hết hạn giữ, đã thanh toán, hoặc đã có 5 yêu cầu; 503 `PAYMENT_UNAVAILABLE`.

### GET /api/v1/payments/{id} — chủ đơn hoặc nhân viên

```json
{
  "id": 7, "bookingId": 31, "bookingCode": "WBO261205-7K3QXM", "bookingStatus": "PENDING",
  "reference": "WBOTT7K3QXM2A", "option": "FULL", "amount": 2900000.00, "status": "PENDING",
  "reviewReason": null, "expiresAt": "…", "paidAt": null, "createdAt": "…",
  "transfer": { "bankName": "Vietcombank", "bankBin": "970436", "accountNumber": "0071001234567",
    "accountName": "CONG TY WBO", "amount": 2900000.00, "content": "WBOTT7K3QXM2A",
    "qrPayload": "000201010212385700…6304ABCD" }
}
```

`transfer` chỉ có khi yêu cầu còn `PENDING`. `qrPayload` là chuỗi VietQR (EMVCo); giao diện vẽ chuỗi này thành mã QR. Giao diện hỏi lại endpoint này để biết khi nào tiền về. Người khác nhận 404 `PAYMENT_NOT_FOUND`.

### POST /api/v1/payments/bank-transfers/webhook — dịch vụ đọc sao kê (SePay)

Không cần đăng nhập/CSRF; header `Authorization: Apikey <PAYMENT_WEBHOOK_KEY>` (sai hoặc chưa cấu hình khóa → 401 `WEBHOOK_UNAUTHORIZED`). Body theo định dạng SePay: `id`, `accountNumber`, `code`, `content`, `transferType` (`in`), `transferAmount`, `referenceCode`. Server tìm mã `WBOTT…` trong `code` rồi `content`.

Luôn trả 200 với `data.result`: `APPLIED`, `AMOUNT_MISMATCH`, `LATE_PAYMENT`, `OVERPAID`, `ALREADY_PAID`, `DUPLICATE_EVENT` (cùng `id` gửi lại), `UNKNOWN_REFERENCE`, `IGNORED_ACCOUNT`, `IGNORED` (tiền ra). Mỗi `id` chỉ xử lý một lần (`payment_events` unique). Khóa đơn rồi tới thanh toán, cập nhật có điều kiện, nên webhook lặp hoặc song song không ghi nhận tiền hai lần.

### Hủy và hoàn tiền

- Khách tự hủy: như mục 11; nếu đã thanh toán thì chỉ trước `freeCancelUntil` (sau đó 409, liên hệ khách sạn). Nhân viên hủy được bất cứ lúc nào khi `PENDING`/`CONFIRMED`.
- Khi hủy, mỗi khoản đã áp vào đơn tạo một yêu cầu hoàn đủ số tiền (`refunds`, `PENDING`). Tiền chuyển khoản được khách sạn chuyển trả thủ công rồi ghi nhận ở mục 14.

### Email

Ghi vào hàng đợi `notifications` trong cùng giao dịch, gửi bằng job mỗi 30 giây khi `MAIL_ENABLED=true`: `PAYMENT_RECEIVED`, `BOOKING_CONFIRMED` (nhân viên xác nhận), `BOOKING_CANCELLED`, `BOOKING_EXPIRED`, `REFUND_REQUESTED`, `REFUND_COMPLETED`. Lỗi gửi thử lại tối đa 5 lần và không ảnh hưởng đơn.

## 14. Đối soát thanh toán và hoàn tiền — lễ tân và quản trị (05/12/2026)

`ADMIN` và `RECEPTIONIST` xem; chỉ `ADMIN` ghi nhận tiền (403 `ACCESS_DENIED` với lễ tân). Tất cả POST cần CSRF.

### GET /api/v1/payments

Query: `page` (0), `size` (20, tối đa 100), `sort` `createdAt|id,asc|desc` (mặc định `createdAt,desc`), `status` (`PENDING|PAID|FAILED|EXPIRED`), `review` (`true`: khoản bị gắn cờ mà chưa có yêu cầu hoàn), `q` (mã thanh toán, mã đơn hoặc email khách, khớp đủ). Mỗi dòng:

```json
{ "id": 7, "bookingId": 31, "bookingCode": "WBO261205-7K3QXM", "bookingStatus": "EXPIRED",
  "customerEmail": "an@example.com", "hotelName": "An Hòa Hotel", "reference": "WBOTT7K3QXM2A",
  "option": "FULL", "amount": 2900000.00, "receivedAmount": 2900000.00, "status": "PAID",
  "reviewReason": "LATE_PAYMENT", "applied": false, "transactionId": "FT26120512345",
  "refundStatus": null, "createdAt": "…", "paidAt": "…" }
```

### POST /api/v1/payments/{id}/confirm — ADMIN

Body `{ "transaction": "FT26120512345" }` (≤ 80 ký tự: chữ, số, `. _ -`, khoảng trắng). Dùng khi đã thấy tiền trên sao kê mà webhook không về (hoặc khách chuyển sai số tiền rồi bổ sung đủ). Ghi nhận đúng số tiền của yêu cầu theo cùng quy tắc webhook (mục 13). Trả `{ "result": "APPLIED|LATE_PAYMENT|OVERPAID", "payment": { …như GET /api/v1/payments/{id} } }`. 409 khi khoản đã ghi nhận hoặc mã giao dịch đã dùng. Ghi `audit_events` `PAYMENT_CONFIRMED_MANUALLY`.

### POST /api/v1/payments/{id}/refund — ADMIN

Body `{ "reason": "…" }` (bắt buộc, ≤ 450). Chỉ cho khoản `PAID` chưa áp vào đơn (`LATE_PAYMENT`, `OVERPAID`); khoản đã áp được hoàn khi hủy đơn. Tạo yêu cầu hoàn đủ số tiền, gửi email `REFUND_REQUESTED`. 409 khi không đủ điều kiện hoặc đã có yêu cầu hoàn.

### GET /api/v1/refunds

Query: `page`, `size`, `sort` như trên, `status` (`PENDING|REFUNDED|FAILED`). Mỗi dòng: `id`, `paymentId`, `bookingId`, `bookingCode`, `customerEmail`, `hotelName`, `paymentReference`, `transactionId`, `amount`, `reason`, `status`, `reference`, `createdAt`, `refundedAt`.

### POST /api/v1/refunds/{id}/complete — ADMIN

Body `{ "reference": "FT26120599" }` (mã giao dịch chuyển trả, quy tắc như `transaction`). `PENDING` → `REFUNDED`, gửi email `REFUND_COMPLETED`, ghi `audit_events` `REFUND_COMPLETED`. 409 khi đã xử lý.

## 15. Quản trị — ADMIN (05/12/2026)

Tất cả dưới `/api/v1/admin`, chỉ `ADMIN` (403 với vai trò khác, 401 khi chưa đăng nhập). POST/PUT/DELETE cần CSRF. Danh sách: `page` (0), `size` (20, tối đa 100), `sort` như từng mục.

**Phiên bản:** dữ liệu sửa được có `version`. `GET` chi tiết, tạo và sửa trả header `ETag: "<version>"`. `PUT` bắt buộc `If-Match: "<version>"` (thiếu/sai định dạng 400); người khác đã sửa trước → 409 `VERSION_CONFLICT`. Mã/email/mã số thuế trùng → 409 `DATA_CONFLICT`. Mọi thao tác ghi `audit_events`.

### Khách sạn

| Endpoint | Ghi chú |
| --- | --- |
| `GET /hotels?q=&sort=id\|name,asc\|desc` | `q` khớp một phần tên hoặc thành phố |
| `GET /hotels/{id}` | 404 `HOTEL_NOT_FOUND` |
| `POST /hotels` | 201 |
| `PUT /hotels/{id}` | `If-Match` |

Body: `name` (≤150), `address` (≤255), `city` (≤100, tùy chọn), `contactEmail`, `phone` (8–15 số, có thể có `+`), `latitude`/`longitude` (cùng có hoặc cùng bỏ), `timezone` (IANA, ví dụ `Asia/Ho_Chi_Minh`), `checkInTime`, `checkOutTime` (`HH:mm`), `cancellationPolicy` (`FULL_REFUND_24H_V1`). Dữ liệu trả thêm `roomTypes`, `rooms`, `version`. Đơn đã đặt giữ giờ nhận phòng, múi giờ và chính sách lúc đặt.

### Loại phòng và giá

| Endpoint | Ghi chú |
| --- | --- |
| `GET /room-types?hotelId=&active=&sort=id\|name,…` | |
| `GET /room-types/{id}` | 404 `ROOM_TYPE_NOT_FOUND` |
| `POST /room-types` | 201; khách sạn phải tồn tại |
| `PUT /room-types/{id}` | `If-Match`; không đổi `hotelId` (400) |

Body: `hotelId`, `name` (≤100), `description`, `capacity` (1–100), `basePrice` (số nguyên ₫ ≥ 1), `active`. Giá và sức chứa mới chỉ áp cho đơn mới. `active=false`: ngừng bán, biến mất khỏi catalog công khai; đơn cũ giữ nguyên.

### Phòng vật lý

| Endpoint | Ghi chú |
| --- | --- |
| `GET /rooms?hotelId=&roomTypeId=&q=&sort=code\|id,…` | `q` khớp một phần mã hoặc tên phòng |
| `GET /rooms/{id}` | 404 `ROOM_NOT_FOUND` |
| `POST /rooms` | 201; loại phòng phải đang bán |
| `PUT /rooms/{id}` | `If-Match`; đổi loại phòng bị chặn (409) khi phòng còn đơn chưa trả phòng |
| `POST /rooms/{id}/lock`, `/unlock` | Ngừng/mở bán; 409 nếu đã ở trạng thái đó |

Body: `code` (≤50, chữ/số `. _ -`, duy nhất), `name` (≤150), `roomTypeId`, `floorNumber` (−5…200, tùy chọn). Giá và sức chứa lấy từ loại phòng. Dữ liệu: `id, code, name, roomTypeId, roomTypeName, hotelId, hotelName, floorNumber, locked, upcomingBookings, version`. Phòng ngừng bán không còn được chọn cho đơn mới; đơn đang giữ phòng vẫn hợp lệ (`upcomingBookings` cho biết số đơn cần sắp xếp).

### Tài khoản

| Endpoint | Ghi chú |
| --- | --- |
| `GET /users?q=&role=&enabled=&sort=id\|email\|createdAt,…` | `q` khớp một phần email hoặc tên; không trả mật khẩu |
| `PUT /users/{id}/role` | Body `{ "role": "ADMIN" \| "RECEPTIONIST" \| "CUSTOMER" }`; mỗi tài khoản một vai trò |
| `POST /users/{id}/lock`, `/unlock` | Khóa/mở khóa |

Không tự đổi vai trò/khóa chính mình (409). Luôn còn ít nhất một ADMIN đang hoạt động (409). Đổi vai trò hoặc khóa làm phiên đăng nhập hiện tại của tài khoản đó hết hiệu lực. Dữ liệu: `id, email, fullName, phone, role, enabled, createdAt, lastLogin`.

### Đối tác

| Endpoint | Ghi chú |
| --- | --- |
| `GET /partners?q=&sort=id\|name,…` | `q` khớp một phần tên |
| `GET /partners/{id}` | 404 `PARTNER_NOT_FOUND` |
| `POST /partners`, `PUT /partners/{id}` | Body `name, contact, taxCode` (duy nhất), `address`; PUT cần `If-Match` |
| `GET /partners/{id}/rooms` | Phòng đã liên kết (cột như danh sách phòng) |
| `PUT /partners/{id}/rooms/{roomId}` | Liên kết; 409 nếu đã liên kết |
| `DELETE /partners/{id}/rooms/{roomId}` | Bỏ liên kết; 404 `PARTNER_ROOM_NOT_LINKED` |

### Đã bỏ

Các quy tắc phân quyền cho đường dẫn cũ không có controller (`/api/rooms` ghi, `/api/bookings`, `/api/admin/**`) đã được gỡ; dùng các endpoint `/api/v1` ở trên.

## 16. Vận hành khách sạn — phân công, buồng phòng, phân phòng, catalog phụ (14/12/2026)

### Phân công lễ tân theo khách sạn

- `ADMIN` làm việc trên mọi khách sạn. `RECEPTIONIST` chỉ thấy và thao tác đơn, thanh toán, hoàn tiền, buồng phòng của khách sạn được phân công. Bản ghi của khách sạn khác trả 404 như không tồn tại.
- Migration V19 phân công mọi lễ tân đang có vào mọi khách sạn đang có (giữ hành vi cũ). Lễ tân mới hoặc khách sạn mới cần ADMIN phân công.
- `GET /api/v1/staff/hotels` (ADMIN, RECEPTIONIST): khách sạn của người đang đăng nhập (`id, name, city`), dùng cho ô lọc.
- `GET /api/v1/admin/users/{id}/hotels`, `PUT /api/v1/admin/users/{id}/hotels` body `{ "ids": [1, 2] }` (ADMIN): thay toàn bộ danh sách. Chỉ cho tài khoản `RECEPTIONIST` (409 nếu khác); khách sạn không tồn tại → 400.

### Buồng phòng

Mỗi phòng có `housekeeping_status`: `CLEAN` (sẵn sàng), `DIRTY` (cần dọn), `CLEANING`. Trả phòng đặt các phòng của đơn thành `DIRTY`. Nhận phòng cần mọi phòng khách ngủ đêm nay ở trạng thái `CLEAN`, nếu không trả 409 `ROOM_NOT_READY`. Trạng thái buồng phòng không ảnh hưởng việc bán phòng (việc đó do khóa phòng của ADMIN).

- `GET /api/v1/housekeeping/rooms?hotelId=&status=&q=&page=&size=` (ADMIN, RECEPTIONIST; mặc định 50/trang): `id, code, name, floorNumber, roomTypeName, hotelId, hotelName, locked, status, note, updatedAt, occupiedBy` (mã đơn đang ở đêm nay), `arrivingBooking` (đơn đã xác nhận nhận phòng hôm nay), `departingBooking` (đơn đang ở, trả phòng hôm nay). "Hôm nay" theo giờ Việt Nam.
- `PUT /api/v1/housekeeping/rooms/{id}` body `{ "status": "CLEAN|DIRTY|CLEANING", "note": "…" }` (≤ 255).

### Phân phòng (đổi phòng cho khách)

- Trong chi tiết đơn, mỗi dòng `rooms[]` có thêm `roomId`, `roomCode`, `housekeeping`. `actions` của nhân viên có `MOVE_ROOM` khi đơn `PENDING`/`CONFIRMED`/`CHECKED_IN` và còn đêm phía trước.
- `GET /api/v1/bookings/{id}/rooms/{roomId}/options`: phòng cùng loại, không khóa, trống cho các đêm còn lại (phòng sạch xếp trước).
- `POST /api/v1/bookings/{id}/rooms/{roomId}/move` body `{ "toRoomId": 12 }`: chuyển các đêm còn lại (toàn bộ nếu chưa tới ngày nhận) sang phòng mới. Giá không đổi. Phòng khách đã ngủ trở thành `DIRTY`. 400 nếu khác loại phòng; 409 `ROOM_NOT_AVAILABLE` nếu phòng mới không trống. Khóa các phòng theo thứ tự id như khi đặt phòng.

### Catalog phụ (ADMIN)

| Endpoint | Ghi chú |
| --- | --- |
| `GET /api/v1/admin/services?hotelId=&active=`, `POST`, `PUT /{id}` | `hotelId, name (≤120), description, unitPrice (₫, số nguyên ≥ 0), unit (≤30), imageUrl (https), active`. Không đổi khách sạn. Đơn cũ giữ tên và giá dịch vụ lúc đặt. |
| `GET /api/v1/admin/suggestions?hotelId=&active=`, `POST`, `PUT /{id}` | `hotelId, name (≤150), category (≤50), description, address, latitude/longitude (cùng có hoặc cùng bỏ), imageUrl (https), active` |
| `GET /api/v1/admin/amenities`, `POST`, `PUT /{id}` | `name (≤100, duy nhất), icon, active`; dữ liệu có `roomTypes` (số loại phòng đang dùng) |
| `GET`, `PUT /api/v1/admin/room-types/{id}/amenities` | Body `{ "ids": [...] }` thay toàn bộ (≤ 50) |
| `GET`, `PUT /api/v1/admin/rooms/{id}/images` | Body `{ "urls": [...] }`, tối đa 10 đường dẫn `https://`; ảnh đầu của phòng đầu tiên làm ảnh đại diện trong catalog |

Mục `active=false` biến mất khỏi catalog công khai. Mọi thao tác ghi `audit_events`.

### Migration

- `V18` (Java): bỏ ràng buộc unique không tên trên `refunds.payment_id` (một khoản có thể hoàn nhiều lần khi đổi ngày rồi hủy), thêm index.
- `V19` (SQL): bảng `staff_hotels`; cột buồng phòng trên `rooms`; `notifications.read_at`; hình thức thanh toán `BALANCE`; mẫu email `BOOKING_CREATED`, `BOOKING_CHANGED` (dùng ở mục 17).

## 17. Đổi ngày lưu trú, thanh toán phần còn lại, thông báo, phiếu xác nhận — khách hàng (14/12/2026)

### Đổi ngày lưu trú

Giữ nguyên loại phòng, số phòng, số khách và dịch vụ; tiền phòng tính theo **giá hiện tại** của loại phòng. Giữ phòng cũ nếu còn trống, nếu không chọn phòng khác cùng loại.

- Chủ đơn: đơn `PENDING`/`CONFIRMED`, trước `freeCancelUntil`. Nhân viên của khách sạn (mục 16): `PENDING`/`CONFIRMED` bất cứ lúc nào. Ngày nhận mới từ hôm nay (giờ khách sạn), 1–30 đêm, khác ngày cũ.
- `actions` thêm `CHANGE_DATES` khi được đổi.
- `GET /api/v1/bookings/{id}/change-quote?checkIn=&checkOut=`: chỉ tính, không giữ phòng.

```json
{ "checkIn": "2026-12-24", "checkOut": "2026-12-26", "nights": 2, "pricePerNight": 1000000,
  "roomsTotal": 2000000, "servicesTotal": 0, "oldTotal": 3000000, "newTotal": 2000000,
  "paidAmount": 3000000, "extraToPay": 0, "refundAmount": 1000000,
  "roomsNeeded": 1, "roomsFree": 1, "available": true }
```

- `POST /api/v1/bookings/{id}/change-dates` body `{ "checkIn", "checkOut" }` (CSRF): trả đơn sau khi đổi.
  - Rẻ hơn số đã trả: mở hoàn tiền phần chênh lệch (từ khoản thanh toán mới nhất).
  - Đắt hơn: phần thiếu là `payment.dueAmount`; khách trả bằng `BALANCE` (dưới đây) hoặc tại quầy.
  - Đơn `PENDING`: yêu cầu chuyển khoản đang mở bị đóng (số tiền đã cũ), hạn giữ phòng giữ nguyên.
  - `freeCancelUntil` tính lại theo ngày nhận mới. Gửi email/thông báo `BOOKING_CHANGED`.
  - Lỗi: 400 ngày sai; 404 không phải chủ đơn/nhân viên khách sạn; 409 quá hạn, trạng thái không cho phép, loại phòng ngừng bán, hoặc `ROOM_NOT_AVAILABLE`.
  - Đồng thời: khóa đơn rồi khóa các phòng của loại phòng theo thứ tự id, như khi đặt phòng.

### Thanh toán phần còn lại (BALANCE)

- `POST /api/v1/bookings/{id}/payments` nhận thêm `"option": "BALANCE"` cho đơn `CONFIRMED`/`CHECKED_IN` còn `dueAmount` > 0 (sau khi đặt cọc hoặc đổi ngày đắt hơn). Số tiền = `dueAmount`, không có hạn giữ. 409 khi không còn khoản phải trả.
- `actions` của chủ đơn có `PAY_BALANCE` khi còn phải trả và thanh toán online đang bật.
- `paidAmount` là tổng khoản đã áp vào đơn; `dueAmount` = tổng tiền − (đã trả − đã/đang hoàn).
- Một khoản thanh toán có thể có nhiều lần hoàn (đổi ngày rồi hủy). Hủy đơn hoàn phần còn lại của từng khoản.

### Thông báo trong web — CUSTOMER

Cùng nội dung với email (mục 13), kể cả khi mail tắt. Loại thêm: `BOOKING_CREATED`, `BOOKING_CHANGED`.

| Endpoint | Ghi chú |
| --- | --- |
| `GET /api/v1/notifications/me?page=&size=&unread=` | `id, bookingId, bookingCode, type, subject, body, createdAt, readAt`, mới nhất trước |
| `GET /api/v1/notifications/me/unread-count` | `{ "count": 3 }` |
| `POST /api/v1/notifications/{id}/read` | 404 nếu không phải thông báo của mình |
| `POST /api/v1/notifications/me/read-all` | `{ "updated": 3 }` |

### Phiếu xác nhận

Dữ liệu đơn (mục 11) có thêm `hotel: { name, address, phone, email }`. Phiếu xác nhận/biên nhận (không phải hóa đơn VAT) do giao diện dựng từ dữ liệu đơn và in/lưu PDF bằng trình duyệt.

## 18. Thanh toán qua cổng VNPAY (15/12/2026)

Giao thức VNPAY 2.1.0 (HMAC-SHA512). Bật bằng `VNPAY_ENABLED=true` cùng `VNPAY_TMN_CODE`, `VNPAY_HASH_SECRET`, `VNPAY_RETURN_URL` (mặc định URL sandbox). Thẻ ATM/Visa/Master/QR đều chọn trên trang VNPAY.

### Tạo yêu cầu — `POST /api/v1/bookings/{id}/payments` (CUSTOMER)

Body thêm `method`: `VIETQR` (mặc định, như mục 13) hoặc `VNPAY`. Cùng quy tắc `option`, `Idempotency-Key`, giới hạn 5 yêu cầu.

Với `VNPAY`, `data` thêm `method: "VNPAY"`, `payUrl` (trang VNPAY đã ký; giao diện chuyển trình duyệt sang đó), `transfer: null`. Link hết hạn sau 15 phút hoặc khi hết giữ phòng (lấy mốc sớm hơn); gửi lại cùng `Idempotency-Key` nhận link mới cho cùng mã `vnp_TxnRef`. Chưa cấu hình → 503 `PAYMENT_UNAVAILABLE`.

Mỗi dòng `payment.payments[]` có thêm `method` (`VIETQR`/`VNPAY`). `GET /api/v1/bookings/{id}` → `payment.paymentMethods`: các phương thức đang bật, VNPAY trước (`["VNPAY","VIETQR"]`). `onlinePaymentAvailable` = có ít nhất một phương thức.

### Kết quả — `GET /api/v1/payments/vnpay/ipn` (public, VNPAY gọi)

Kiểm tra chữ ký, mã TMN, mã đơn (`vnp_TxnRef`), số tiền. Trả đúng định dạng VNPAY, không bọc envelope:

| RspCode | Khi nào |
| --- | --- |
| `00` | Đã ghi nhận (thành công → ghi tiền như webhook mục 13; thất bại/khách hủy → yêu cầu `FAILED`) |
| `01` | Không tìm thấy yêu cầu VNPAY |
| `02` | Yêu cầu đã xử lý trước đó |
| `04` | Sai số tiền |
| `97` | Sai chữ ký |
| `99` | Lỗi khác |

Thành công khi `vnp_ResponseCode=00` và `vnp_TransactionStatus=00`. Tiền về muộn (hết giữ phòng, phòng đã bán) vẫn ghi `LATE_PAYMENT` để hoàn như VietQR.

### Trang quay về — `GET /api/v1/payments/vnpay/return` (public)

Trang `/payments/vnpay/return` của giao diện chuyển nguyên query string VNPAY sang đây. Cùng quy tắc với IPN (cả hai đều có chữ ký VNPAY, cái nào tới trước thì ghi nhận; máy chạy local không nhận được IPN vẫn xác nhận được đơn). Trả `{ result, bookingId, responseCode }`, `result` là `APPLIED`, `ALREADY_PAID`, `LATE_PAYMENT`, `OVERPAID`, `FAILED`, `AMOUNT_MISMATCH`, `UNKNOWN_REFERENCE`. Sai chữ ký → 400 `INVALID_SIGNATURE`.

### Hoàn tiền

Như VietQR: lễ tân/ADMIN hoàn trên cổng quản trị VNPAY (merchantv2) rồi bấm hoàn tất ở trang đối soát. Chưa gọi API hoàn tiền của VNPAY.

## 19. Tải ảnh lên Cloudinary — ADMIN (16/12/2026)

`POST /api/v1/admin/images/upload-ticket` (ADMIN, cần CSRF), body `{ "purpose": "ROOM|SERVICE|SUGGESTION" }`. Mỗi lần gọi dùng cho **một** ảnh:

```json
{
  "uploadUrl": "https://api.cloudinary.com/v1_1/<cloud>/image/upload",
  "fields": { "allowed_formats": "jpg,png,webp", "api_key": "…", "asset_folder": "stayly/rooms", "public_id": "stayly/rooms/<uuid>", "signature": "…", "timestamp": "…", "transformation": "c_limit,h_1600,w_1600,q_auto" },
  "maxBytes": 10485760
}
```

1. Trình duyệt gửi `multipart/form-data` gồm nguyên `fields` và `file` tới `uploadUrl` (không kèm cookie). Sửa bất kỳ trường nào thì Cloudinary từ chối vì sai chữ ký; chữ ký có hạn 1 giờ.
2. Cloudinary trả `secure_url`; frontend lưu đường dẫn đó qua `PUT /admin/rooms/{id}/images` hoặc `imageUrl` của dịch vụ/gợi ý (mục 16). Chưa lưu thì ảnh chưa gắn vào đâu.

Lỗi: 400 `purpose` sai; 401/403 không phải ADMIN; 503 `IMAGE_UPLOAD_UNAVAILABLE` khi thiếu `CLOUDINARY_*`. Dán đường dẫn `https://` vẫn dùng được như cũ. `maxBytes` do frontend kiểm tra trước khi gửi. Không có migration.
