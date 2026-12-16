package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;

/** Date change rules DN-xx: API contract section 17. */
class StayChangeBusinessTests extends BusinessTestSupport {
  private MockHttpSession guest;
  private MockHttpSession other;
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    guest = customer();
    other = customer();
  }

  @Test
  @DisplayName("DN-01: Đổi ngày tính tiền phòng theo giá hiện tại, dịch vụ giữ giá lúc đặt")
  void roomsAtTodaysPriceServicesAtTheOldOne() throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 1);
    long breakfast = service(hotel, "150000", true);
    long id =
        book(guest, key(),
                stay(type, in, in.plusDays(2), 1, 1,
                    ",\"services\":[{\"serviceId\":" + breakfast + ",\"quantity\":2}]"))
            .expect(201)
            .id("$.data.booking.id");
    db.update("update room_types set base_price=? where id=?", new BigDecimal("1200000"), type);
    db.update("update hotel_services set unit_price=? where id=?", new BigDecimal("200000"), breakfast);
    var reply = changeDates(guest, id, in, in.plusDays(3)).expect(200);
    // 1.200.000 × 3 nights + 150.000 × 2
    assertThat(reply.money("$.data.roomsTotal")).isEqualByComparingTo("3600000");
    assertThat(reply.money("$.data.servicesTotal")).isEqualByComparingTo("300000");
    assertThat(reply.money("$.data.booking.totalPrice")).isEqualByComparingTo("3900000");
  }

  @Test
  @DisplayName("DN-02: Dời sang kỳ chồng lên kỳ cũ vẫn được dù chỉ có một phòng; đêm bỏ ra bán lại được")
  void theOldNightsDoNotBlockTheNewOnes() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    long id = booked(guest, type, in, in.plusDays(2));
    changeDates(guest, id, in.plusDays(1), in.plusDays(3)).expect(200);
    book(other, type, in.plusDays(2), in.plusDays(3)).expect(409, "ROOM_NOT_AVAILABLE");
    book(other, type, in, in.plusDays(1)).expect(201);
  }

  @ParameterizedTest(name = "dời {0} ngày, ở {1} đêm → {2}")
  @CsvSource({"0,2,400", "3,0,400", "3,31,400", "3,30,200", "3,1,200"})
  @DisplayName("DN-03: Ngày mới phải khác ngày cũ và dài 1–30 đêm")
  void newDatesFollowTheStayRules(int shift, int nights, int status) throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(2));
    changeDates(guest, id, in.plusDays(shift), in.plusDays(shift + nights)).expect(status);
  }

  @Test
  @DisplayName("DN-04: Đổi ngày đơn chờ thanh toán thì đóng yêu cầu cũ và không gia hạn giữ phòng")
  void openTransferIsClosedAndTheHoldIsNotExtended() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    var hold = detail(guest, id).time("$.data.payment.holdExpiresAt");
    var request = pay(guest, id, "FULL").expect(201);
    var changed = changeDates(guest, id, in, in.plusDays(2)).expect(200);
    assertThat(changed.time("$.data.payment.holdExpiresAt")).isEqualTo(hold);
    assertThat(read(guest, "/api/v1/payments/{id}", request.id("$.data.id")).<String>get("$.data.status"))
        .isNotEqualTo("PENDING");
  }

  @Test
  @Disabled("DN-09: lỗi đã biết, tiền vẫn được áp vào đơn; xem mục Lỗi đã biết trong docs/NGHIEP-VU-VA-TEST.md")
  @DisplayName("DN-09: Chuyển theo mã cũ sau khi rút ngắn kỳ ở: tiền vượt tổng đơn không áp vào đơn")
  void oldTransferAboveTheNewTotalIsNotApplied() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(3));
    String old = pay(guest, id, "FULL").expect(201).get("$.data.reference");
    changeDates(guest, id, in, in.plusDays(1)).expect(200);
    // 3.000.000 arrives for a stay that now costs 1.000.000.
    String result = transfer(old, "3000000");
    assertThat(result).isIn("OVERPAID", "LATE_PAYMENT");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("0");
  }

  @Test
  @DisplayName("DN-05: Hạn hủy miễn phí tính lại theo ngày nhận phòng mới")
  void freeCancellationMovesWithTheStay() throws Exception {
    long id = booked(guest, roomType(hotel("14:00"), "1000000", 2, 1), in, in.plusDays(1));
    var changed = changeDates(guest, id, in.plusDays(5), in.plusDays(6)).expect(200);
    assertThat(changed.time("$.data.freeCancelUntil"))
        .isEqualTo(in.plusDays(4).atTime(LocalTime.of(14, 0)).atZone(VIETNAM).toInstant());
  }

  @Test
  @DisplayName("DN-06: Không đổi ngày khi khách đã nhận phòng hoặc loại phòng ngừng bán")
  void notAfterCheckInNorForARetiredType() throws Exception {
    long hotel = hotel("00:00");
    var desk = receptionist(hotel);
    long staying = booked(guest, roomType(hotel, "1000000", 2, 1), today(), today().plusDays(1));
    act(desk, staying, "confirm").expect(200);
    act(desk, staying, "check-in").expect(200);
    changeDates(desk, staying, today(), today().plusDays(2)).expect(409);

    long retired = roomType(hotel, "1000000", 2, 1);
    long id = booked(guest, retired, in, in.plusDays(1));
    db.update("update room_types set active=false where id=?", retired);
    changeDates(guest, id, in, in.plusDays(2)).expect(409);
  }

  @Test
  @DisplayName("DN-07: Đổi ngày thất bại thì đơn, tiền và phòng giữ nguyên")
  void aRefusedChangeKeepsTheBooking() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    long id = booked(guest, type, in, in.plusDays(1));
    booked(other, type, in.plusDays(1), in.plusDays(2));
    changeDates(guest, id, in, in.plusDays(2)).expect(409, "ROOM_NOT_AVAILABLE");
    var kept = detail(guest, id);
    assertThat(kept.<String>get("$.data.booking.checkOut")).isEqualTo(in.plusDays(1).toString());
    assertThat(kept.money("$.data.booking.totalPrice")).isEqualByComparingTo("1000000");
    book(other, type, in, in.plusDays(1)).expect(409, "ROOM_NOT_AVAILABLE");
  }

  @Test
  @DisplayName("DN-08: Xem trước giá đổi ngày không giữ phòng và không đổi đơn")
  void aQuoteHoldsNothing() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    long id = booked(guest, type, in, in.plusDays(1));
    var quote =
        read(guest, "/api/v1/bookings/{id}/change-quote?checkIn={in}&checkOut={out}", id, in, in.plusDays(2))
            .expect(200);
    assertThat(quote.money("$.data.newTotal")).isEqualByComparingTo("2000000");
    assertThat(quote.<Boolean>get("$.data.available")).isTrue();
    assertThat(detail(guest, id).money("$.data.booking.totalPrice")).isEqualByComparingTo("1000000");
    book(other, type, in.plusDays(1), in.plusDays(2)).expect(201);
  }
}
