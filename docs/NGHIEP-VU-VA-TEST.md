# Quy tắc nghiệp vụ và test

Mỗi dòng là một quy tắc lấy từ nghiệp vụ, kèm nguồn. Tên test trong `src/test/java/.../business/` bắt đầu bằng đúng mã ở đây, nên tìm mã là ra test. Cách thêm quy tắc: [QUY-TRINH-VIET-TEST.md](QUY-TRINH-VIET-TEST.md).

Cột "Nguồn" là số mục trong [API-CONTRACT.md](API-CONTRACT.md).

## Đặt phòng — `BookingBusinessTests`

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| DP-01 | Tổng tiền = giá × số đêm × số phòng + Σ(đơn giá dịch vụ × số lượng) | 11 |
| DP-02 | Kỳ lưu trú 1–30 đêm | 11 |
| DP-03 | Số khách từ số phòng đến sức chứa × số phòng | 11 |
| DP-04 | Mỗi đơn 1–10 phòng | 11 |
| DP-05 | Nhận phòng sớm nhất là hôm nay theo giờ khách sạn | 11 |
| DP-06 | Số lượng mỗi dịch vụ 0,01–1000 | 11 |
| DP-07 | Dịch vụ phải đang bán và không chọn trùng | 11 |
| DP-08 | Ghi chú tối đa 500 ký tự | 11 |
| DP-09 | `Idempotency-Key` dài 8–100 ký tự | 11 |
| DP-10 | Khóa chỉ có tác dụng trong phạm vi một khách | 11 |
| DP-11 | Không đủ số phòng thì từ chối cả đơn, không giữ phòng nào | 11 |
| DP-12 | Phòng phải trống mọi đêm của kỳ | 10, 11 |
| DP-13 | Không bán phòng bị khóa và loại phòng ngừng bán | 11, 15 |
| DP-14 | Đơn mới giữ phòng 15 phút | 13 |
| DP-15 | Trang vượt trang cuối trả rỗng, giữ tổng thật; `size` tối đa 100 | 4 |

## Hủy và hoàn tiền — `CancellationBusinessTests`

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| HUY-01 | Hạn hủy miễn phí là 24 giờ trước giờ nhận phòng | 11; `changes/2026-12-05-thanh-toan-vietqr-khach-hang.md` |
| HUY-02 | Đơn chưa trả tiền tự hủy được tới giờ nhận phòng | 11, 13 |
| HUY-03 | Qua giờ nhận phòng chỉ khách sạn hủy được | 11, 12 |
| HUY-04 | Lý do hủy tối đa 500 ký tự | 11 |
| HUY-05 | Hủy đơn đặt cọc hoàn đúng tiền cọc | 13 |
| HUY-06 | Mỗi khoản đã trả có một yêu cầu hoàn riêng | 13, 17 |
| HUY-07 | Đơn chưa trả tiền thì không mở hoàn tiền | 13 |
| HUY-08 | Đơn đã hủy không xác nhận, thanh toán, đổi ngày được | 12, 13, 17 |
| HUY-09 | Khách đã nhận phòng thì không hủy được đơn | 12 |

## Thanh toán và giữ phòng — `PaymentBusinessTests`

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| TT-01 | Cọc = 30% tổng tiền, làm tròn tới 1.000 ₫ | 13 |
| TT-02 | Tối đa 5 yêu cầu thanh toán mỗi đơn | 13 |
| TT-03 | Chỉ ghi nhận khi chuyển đúng số tiền | 13 |
| TT-04 | Bỏ qua tiền ra và tiền vào tài khoản khác | 13 |
| TT-05 | Tìm mã trong `code` trước, `content` sau | 13 |
| TT-06 | Chuyển lần hai cho yêu cầu đã trả không cộng thêm | 13 |
| TT-07 | Tiền vượt tổng đơn không áp vào đơn, chờ nhân viên hoàn | 13, 14 |
| TT-08 | Tiền tới sau khi hủy không mở lại đơn | 13 |
| TT-09 | Hết hạn giữ: đơn và yêu cầu thanh toán hết hạn, phòng bán lại, khách được báo | 13 |
| TT-10 | Đơn đã xác nhận không bị hết hạn | 13 |
| TT-11 | Một mã giao dịch chỉ ghi nhận cho một khoản | 14 |
| TT-12 | Thông tin chuyển khoản chỉ hiện khi yêu cầu còn chờ | 13 |

## Đổi ngày — `StayChangeBusinessTests`

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| DN-01 | Tiền phòng theo giá hiện tại, dịch vụ giữ giá lúc đặt | 17; `changes/2026-12-14-doi-ngay-thong-bao.md` |
| DN-02 | Đêm của chính đơn không cản việc dời; đêm bỏ ra bán lại được | 17 |
| DN-03 | Ngày mới khác ngày cũ, 1–30 đêm | 17 |
| DN-04 | Đơn chờ thanh toán: đóng yêu cầu cũ, hạn giữ không đổi | 17 |
| DN-05 | Hạn hủy miễn phí tính lại theo ngày mới | 17 |
| DN-06 | Không đổi khi đã nhận phòng hoặc loại phòng ngừng bán | 17 |
| DN-07 | Đổi thất bại thì đơn, tiền, phòng giữ nguyên | 17; `AGENTS.md` mục 3 |
| DN-08 | Xem trước giá không giữ phòng, không đổi đơn | 17 |
| DN-09 | Chuyển theo mã cũ sau khi rút ngắn: tiền vượt tổng đơn không áp vào đơn. **Đang tắt, xem Lỗi đã biết** | 13, 17 |

## Vận hành — `StaffBusinessTests`

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| VH-01 | Lễ tân chưa được phân công thì không thấy gì | 16; `changes/2026-12-14-van-hanh-khach-san.md` |
| VH-02 | Lễ tân chỉ thấy thanh toán, hoàn tiền của khách sạn mình | 16 |
| VH-03 | Nhận phòng trong `[ngày nhận, ngày trả)`, kể cả tới muộn | 12 |
| VH-04 | Nhận phòng cần mọi phòng của đơn đã sạch | 16 |
| VH-05 | Phòng chưa dọn vẫn bán được | 16 |

## Đồng thời — `ConcurrencyBusinessTests` (chỉ PostgreSQL)

| Mã | Quy tắc | Nguồn |
| --- | --- | --- |
| DT-01 | Tám khách cùng đặt phòng cuối: đúng một người được | 11 |
| DT-02 | Tám khách, ba phòng: bán đúng ba phòng khác nhau | 11 |
| DT-03 | Gửi cùng khóa nhiều lần cùng lúc: một đơn | 11 |
| DT-04 | Ngân hàng báo cùng giao dịch nhiều lần cùng lúc: ghi tiền một lần | 13 |
| DT-05 | Hai nhân viên cùng xác nhận: một người thành công | 12 |
| DT-06 | Hủy đúng lúc tiền về: tiền luôn có đường hoàn lại | 13 |
| DT-07 | Hai đơn cùng đổi sang đêm trống cuối: một đơn được | 17 |

## Lỗi đã biết

**DN-09.** Khách đặt 3 đêm (3.000.000 ₫), lấy mã chuyển khoản, đổi còn 1 đêm (1.000.000 ₫) rồi chuyển 3.000.000 ₫ theo mã cũ.

- Theo mục 13: tiền vượt tổng đơn không áp vào đơn, nhân viên hoàn lại.
- Thực tế: kết quả `APPLIED`, đơn được xác nhận với `paidAmount` 3.000.000 ₫. Không có yêu cầu hoàn và khoản này không hiện trong hàng chờ `review=true`, nên 2.000.000 ₫ thừa không ai thấy.
- Sửa xong thì bỏ `@Disabled` ở test DN-09.

## Cần chốt

Contract chưa nói rõ, nên chưa có test. Cột "Hiện tại" là kết quả quan sát ngày 16/12/2026, không phải kết quả đúng.

| Câu hỏi | Hiện tại |
| --- | --- |
| Lấy mã cho 1 đêm (1.000.000 ₫), đổi thành 30 đêm (30.000.000 ₫), rồi chuyển 1.000.000 ₫ theo mã cũ. Có xác nhận đơn không? | Đơn được xác nhận dù mới trả khoảng 3%, dưới mức cọc 30% |
| Khách chuyển hai lần cho cùng một yêu cầu. Ai biết để hoàn lần hai? | Kết quả `ALREADY_PAID`, không hiện trong hàng chờ của nhân viên |
| Khách chuyển sai số tiền rồi chuyển lại đúng. Khoản sai xử lý thế nào? | Khoản đúng được ghi nhận, khoản sai không còn trong hàng chờ |
| Tiền tới sau hạn giữ vài giây, phòng chưa ai đặt, job chưa chạy. Có nhận không? | Nhận và xác nhận đơn |

## Chưa có test nghiệp vụ

- Đổi phòng khi khách đã ngủ ít nhất một đêm (mục 16).
- Thử lại email tối đa 5 lần (mục 13).
- Đồng thời với VNPAY: IPN và trang quay về tới cùng lúc (mục 18).

Các luồng chính về tài khoản, catalog, quản trị, VNPAY, đối soát đã có trong `*ApiTests.java` từ trước và chưa gắn mã quy tắc.
