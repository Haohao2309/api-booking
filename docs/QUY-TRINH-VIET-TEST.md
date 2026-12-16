# Quy trình viết test từ nghiệp vụ

Test trả lời câu hỏi "hệ thống có làm đúng điều đã cam kết không", nên kết quả mong đợi phải lấy từ **nghiệp vụ**, không lấy từ code. Đọc code rồi chép kết quả vào test chỉ chứng minh code làm đúng những gì nó đang làm, kể cả khi nó đang sai.

Danh sách quy tắc và test tương ứng: [NGHIEP-VU-VA-TEST.md](NGHIEP-VU-VA-TEST.md). Cách chạy: [KIEM-THU.md](KIEM-THU.md).

## Nguồn nghiệp vụ, theo thứ tự ưu tiên

1. Yêu cầu và tiêu chí nghiệm thu của công việc đang làm.
2. [API-CONTRACT.md](API-CONTRACT.md). Mục mới hơn thay mục cũ khi hai mục nói khác nhau.
3. Mục "Giả định cần chốt" trong `docs/changes/`.
4. Quy tắc chung trong `AGENTS.md`.

Không nguồn nào nói rõ thì **hỏi người phụ trách nghiệp vụ**. Không mở code ra để lấy câu trả lời.

## Các bước

### Bước 1. Viết quy tắc thành câu kiểm tra được

Mỗi quy tắc một dòng, một ý, có mã. Câu đạt yêu cầu khi người không biết code cũng nói được đúng hay sai.

| Chưa đạt | Đạt |
| --- | --- |
| Kiểm tra số đêm | DP-02: Kỳ lưu trú từ 1 đến 30 đêm; ngoài khoảng trả 400 |
| Hủy đơn hoạt động | HUY-05: Hủy đơn đã đặt cọc thì mở hoàn đúng số tiền cọc |

Tiền tố: `DP` đặt phòng, `HUY` hủy, `TT` thanh toán, `DN` đổi ngày, `VH` vận hành, `DT` đồng thời. Thêm nhóm mới thì thêm tiền tố vào bảng quy tắc.

### Bước 2. Tìm tình huống cho từng quy tắc

Đi qua đủ các câu hỏi sau, câu nào không áp dụng thì bỏ qua:

- **Đúng:** trường hợp bình thường cho kết quả gì?
- **Biên:** ngay trước, đúng và ngay sau ngưỡng. Quy tắc "1–30 đêm" cần 0, 1, 30, 31.
- **Sai:** dữ liệu nào bị từ chối, mã lỗi nào?
- **Không để lại dấu vết:** thao tác bị từ chối có làm đổi đơn, phòng hay tiền không?
- **Quyền:** người khác, vai trò khác, khách sạn khác thì sao?
- **Trạng thái:** thao tác này ở từng trạng thái của đơn thì sao?
- **Lặp lại:** bấm hai lần, gửi lại cùng khóa?
- **Đồng thời:** hai người làm cùng lúc?

Ưu tiên quy tắc mà sai thì mất tiền, trùng phòng hoặc lộ dữ liệu.

### Bước 3. Tính kết quả mong đợi bằng tay

Ghi phép tính trong test để người đọc kiểm tra lại được. Không gọi hàm của ứng dụng để ra số mong đợi.

```java
// 1.000.000 × 3 đêm × 2 phòng + 150.000 × 4 suất = 6.600.000
.andExpect(jsonPath("$.data.booking.totalPrice").value(6600000.0))
```

### Bước 4. Chọn loại test

| Cần chứng minh | Loại test | Vị trí |
| --- | --- | --- |
| Quy tắc người dùng thấy được qua API | Test nghiệp vụ | `src/test/java/.../business/*BusinessTests.java` |
| Hai người thao tác cùng lúc | Test đồng thời, **bắt buộc PostgreSQL** | `business/ConcurrencyBusinessTests.java` |
| Phép tính hoặc nhánh lỗi khó tạo qua API | Unit test | `service/*Test.java` |
| Ai được gọi API nào | Ma trận quyền | `PermissionMatrixTests.java` |
| Luồng trên server đang chạy | Postman | `postman/` |

Chọn loại thấp nhất đủ chứng minh quy tắc. H2 không chứng minh được khóa của PostgreSQL.

### Bước 5. Viết test

- `@DisplayName` bắt đầu bằng mã quy tắc và là câu nghiệp vụ.
- Bố cục ba phần: chuẩn bị, thao tác, kiểm tra.
- Thao tác và kiểm tra **qua API**, như người dùng thật. SQL chỉ dùng để chuẩn bị điều API không làm được, ví dụ cho hạn giữ phòng trôi qua.
- Muốn biết phòng đã trống chưa thì đặt thử phòng đó, không đọc bảng nội bộ.
- Mỗi test tự tạo khách sạn và phòng của mình, chạy riêng hay chạy chung đều được.
- Kế thừa `BusinessTestSupport` để dùng sẵn hàm tạo dữ liệu, đặt phòng, chuyển tiền.

### Bước 6. Test đỏ thì xử lý thế nào

1. Đọc lại nguồn nghiệp vụ. Test hiểu sai thì sửa test và ghi lại nguồn.
2. Nguồn nói rõ mà code làm khác thì đó là **lỗi của code**. Báo lại, không sửa kết quả mong đợi cho test xanh.
3. Nguồn mơ hồ thì ghi vào mục "Cần chốt" của bảng quy tắc và hỏi.

Chưa sửa được lỗi ngay thì gắn `@Disabled("mã quy tắc: lý do")` và ghi vào bảng quy tắc. Không xóa test.

### Bước 7. Thử xem test có bắt được lỗi không

Test xanh ngay từ đầu chưa chứng minh được gì. Tạm sửa sai quy tắc trong code (ví dụ đổi 30 thành 31), chạy lại và phải thấy test đỏ, rồi khôi phục code. Làm bước này với quy tắc về tiền, phòng và đồng thời.

### Bước 8. Cập nhật bảng quy tắc

Thêm hoặc sửa dòng trong `NGHIEP-VU-VA-TEST.md`. Quy tắc chưa có test phải ghi rõ là chưa có.

## Checklist khi review

- [ ] Mỗi test có mã quy tắc, và quy tắc có nguồn.
- [ ] Kết quả mong đợi tính bằng tay, đối chiếu được với nguồn.
- [ ] Có giá trị biên cho mọi quy tắc có ngưỡng.
- [ ] Trường hợp bị từ chối có kiểm tra dữ liệu không đổi.
- [ ] Quy tắc về tiền, phòng, đồng thời đã thử làm sai code và thấy test đỏ.
- [ ] Test đồng thời đã chạy trên PostgreSQL.
- [ ] Bảng quy tắc đã cập nhật.
