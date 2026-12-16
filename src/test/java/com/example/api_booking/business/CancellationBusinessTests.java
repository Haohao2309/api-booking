package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;

/** Cancellation and refund rules HUY-xx: API contract sections 11, 12, 13, 17. */
class CancellationBusinessTests extends BusinessTestSupport {
  private MockHttpSession guest;
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    guest = customer();
  }

  @Test
  @DisplayName("HUY-01: Hạn hủy miễn phí là 24 giờ trước giờ nhận phòng của khách sạn")
  void freeUntilOneDayBeforeArrival() throws Exception {
    var reply = book(guest, roomType(hotel("14:00"), "1000000", 2, 1), in, in.plusDays(1)).expect(201);
    var arrival = LocalTime.of(14, 0);
    assertThat(reply.time("$.data.arrivalAt")).isEqualTo(in.atTime(arrival).atZone(VIETNAM).toInstant());
    assertThat(reply.time("$.data.freeCancelUntil"))
        .isEqualTo(in.minusDays(1).atTime(arrival).atZone(VIETNAM).toInstant());
  }

  @Test
  @DisplayName("HUY-02: Đơn chưa trả tiền vẫn tự hủy được sau hạn miễn phí, miễn là chưa tới giờ nhận phòng")
  void unpaidBookingCanBeCancelledUntilArrival() throws Exception {
    // Arrival tonight at 23:59: the free deadline was yesterday.
    long id = booked(guest, roomType(hotel("23:59"), "1000000", 2, 1), today(), today().plusDays(1));
    cancel(guest, id).expect(200);
    assertThat(state(guest, id)).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("HUY-03: Qua giờ nhận phòng khách không tự hủy được, khách sạn vẫn hủy được")
  void onlyTheHotelCancelsAfterArrivalTime() throws Exception {
    long hotel = hotel("00:00");
    long id = booked(guest, roomType(hotel, "1000000", 2, 1), today(), today().plusDays(1));
    cancel(guest, id).expect(409);
    assertThat(state(guest, id)).isEqualTo("PENDING");
    cancel(receptionist(hotel), id).expect(200);
  }

  @ParameterizedTest(name = "{0} ký tự → {1}")
  @CsvSource({"500,200", "501,400"})
  @DisplayName("HUY-04: Lý do hủy tối đa 500 ký tự")
  void reasonLength(int length, int status) throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    send(guest, "{\"reason\":\"" + "ă".repeat(length) + "\"}", "/api/v1/bookings/{id}/cancel", id).expect(status);
  }

  @Test
  @DisplayName("HUY-05: Hủy đơn đã đặt cọc chỉ hoàn đúng số tiền cọc")
  void depositIsRefundedNotTheTotal() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(2));
    paid(guest, id, "DEPOSIT");
    var reply = cancel(guest, id).expect(200);
    // 30% of 2.000.000
    assertThat(reply.money("$.data.payment.refundAmount")).isEqualByComparingTo("600000");
    assertThat(reply.money("$.data.payment.dueAmount")).isEqualByComparingTo("0");
  }

  @Test
  @DisplayName("HUY-06: Đơn trả làm hai lần thì mỗi khoản có một yêu cầu hoàn riêng")
  void everyPaymentIsRefundedOnItsOwn() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    paid(guest, id, "DEPOSIT");
    paid(guest, id, "BALANCE");
    var reply = cancel(guest, id).expect(200);
    assertThat(reply.<List<Object>>get("$.data.payment.refunds[*].amount"))
        .extracting(amount -> new BigDecimal(amount.toString()).intValueExact())
        .containsExactlyInAnyOrder(300000, 700000);
    assertThat(reply.<List<Object>>get("$.data.payment.refunds[*].status")).containsOnly("PENDING");
  }

  @Test
  @DisplayName("HUY-07: Hủy đơn chưa trả tiền không mở hoàn tiền")
  void nothingToRefundWhenNothingWasPaid() throws Exception {
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    pay(guest, id, "FULL").expect(201);
    assertThat(cancel(guest, id).expect(200).<List<Object>>get("$.data.payment.refunds")).isEmpty();
  }

  @Test
  @DisplayName("HUY-08: Đơn đã hủy không xác nhận, thanh toán hay đổi ngày lại được")
  void cancelledIsFinal() throws Exception {
    long hotel = hotel();
    long id = booked(guest, roomType(hotel, "1000000", 2, 1), in, in.plusDays(1));
    cancel(guest, id).expect(200);
    act(receptionist(hotel), id, "confirm").expect(409, "STATE_CONFLICT");
    pay(guest, id, "FULL").expect(409, "STATE_CONFLICT");
    changeDates(guest, id, in.plusDays(3), in.plusDays(4)).expect(409);
    assertThat(state(guest, id)).isEqualTo("CANCELLED");
  }

  @Test
  @DisplayName("HUY-09: Khách đã nhận phòng thì nhân viên cũng không hủy được đơn")
  void checkedInCannotBeCancelled() throws Exception {
    long hotel = hotel("00:00");
    var desk = receptionist(hotel);
    long id = booked(guest, roomType(hotel, "1000000", 2, 1), today(), today().plusDays(1));
    act(desk, id, "confirm").expect(200);
    act(desk, id, "check-in").expect(200);
    cancel(desk, id).expect(409, "STATE_CONFLICT");
    assertThat(state(desk, id)).isEqualTo("CHECKED_IN");
  }
}
