package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpSession;

/** Payment and hold rules TT-xx: API contract sections 13, 14. */
class PaymentBusinessTests extends BusinessTestSupport {
  private MockHttpSession guest;
  private MockHttpSession admin;
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    guest = customer();
    admin = admin();
  }

  private long oneNight(String price) throws Exception {
    return booked(guest, roomType(hotel(), price, 2, 1), in, in.plusDays(1));
  }

  private String reference(long booking, String option) throws Exception {
    return pay(guest, booking, option).expect(201).get("$.data.reference");
  }

  @ParameterizedTest(name = "tổng {0} → cọc {1}")
  @CsvSource({"1000000,300000", "1234000,370000", "1236000,371000"})
  @DisplayName("TT-01: Tiền cọc là 30% tổng tiền, làm tròn tới 1.000 đồng")
  void depositIsThirtyPercent(String total, String deposit) throws Exception {
    // 30%: 300.000 / 370.200 / 370.800
    long id = oneNight(total);
    assertThat(detail(guest, id).money("$.data.payment.depositAmount")).isEqualByComparingTo(deposit);
    assertThat(pay(guest, id, "DEPOSIT").expect(201).money("$.data.amount")).isEqualByComparingTo(deposit);
  }

  @Test
  @DisplayName("TT-02: Mỗi đơn có tối đa 5 yêu cầu thanh toán")
  void fiveRequestsPerBooking() throws Exception {
    long id = oneNight("1000000");
    for (int i = 0; i < 5; i++) pay(guest, id, "FULL").expect(201);
    pay(guest, id, "FULL").expect(409, "STATE_CONFLICT");
  }

  @ParameterizedTest(name = "chuyển {0}")
  @CsvSource({"999999", "1000001"})
  @DisplayName("TT-03: Chuyển thiếu hay thừa 1 đồng đều chưa được ghi nhận; chuyển đúng thì đơn xác nhận")
  void onlyTheExactAmountConfirms(String wrong) throws Exception {
    long id = oneNight("1000000");
    String reference = reference(id, "FULL");
    assertThat(transfer(reference, wrong)).isEqualTo("AMOUNT_MISMATCH");
    assertThat(state(guest, id)).isEqualTo("PENDING");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("0");
    assertThat(transfer(reference, "1000000")).isEqualTo("APPLIED");
    assertThat(state(guest, id)).isEqualTo("CONFIRMED");
  }

  @Test
  @DisplayName("TT-04: Bỏ qua tiền chuyển ra và tiền vào tài khoản khác")
  void otherMoneyIsIgnored() throws Exception {
    long id = oneNight("1000000");
    String reference = reference(id, "FULL");
    assertThat(bank(next(), "0071001234567", "", reference, "out", "1000000")).isEqualTo("IGNORED");
    assertThat(bank(next(), "9999999999", "", reference, "in", "1000000")).isEqualTo("IGNORED_ACCOUNT");
    assertThat(state(guest, id)).isEqualTo("PENDING");
  }

  @Test
  @DisplayName("TT-05: Mã thanh toán trong trường code được ưu tiên hơn nội dung chuyển khoản")
  void codeComesBeforeContent() throws Exception {
    long first = oneNight("1000000");
    long second = oneNight("1000000");
    String inCode = reference(first, "FULL");
    String inContent = reference(second, "FULL");
    assertThat(bank(next(), "0071001234567", inCode, inContent, "in", "1000000")).isEqualTo("APPLIED");
    assertThat(state(guest, first)).isEqualTo("CONFIRMED");
    assertThat(state(guest, second)).isEqualTo("PENDING");
  }

  @Test
  @DisplayName("TT-06: Chuyển lần hai cho yêu cầu đã trả không cộng thêm tiền vào đơn")
  void aPaidRequestIsNotPaidTwice() throws Exception {
    long id = oneNight("1000000");
    String reference = reference(id, "FULL");
    assertThat(transfer(reference, "1000000")).isEqualTo("APPLIED");
    assertThat(transfer(reference, "1000000")).isEqualTo("ALREADY_PAID");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("1000000");
  }

  @Test
  @DisplayName("TT-07: Tiền vượt tổng đơn không áp vào đơn mà chờ nhân viên hoàn lại")
  void moneyAboveTheTotalWaitsForReview() throws Exception {
    long id = oneNight("1000000");
    String deposit = reference(id, "DEPOSIT");
    String full = reference(id, "FULL");
    assertThat(transfer(full, "1000000")).isEqualTo("APPLIED");
    assertThat(transfer(deposit, "300000")).isEqualTo("OVERPAID");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("1000000");
    var queue = read(admin, "/api/v1/payments?review=true&q={ref}", deposit).expect(200);
    assertThat(queue.<List<Object>>get("$.data.items[*].reviewReason")).containsExactly("OVERPAID");
    assertThat(queue.<List<Object>>get("$.data.items[*].applied")).containsExactly(false);
  }

  @Test
  @DisplayName("TT-08: Tiền tới sau khi đơn đã hủy không mở lại đơn")
  void moneyAfterCancellationIsLate() throws Exception {
    long id = oneNight("1000000");
    String reference = reference(id, "FULL");
    cancel(guest, id).expect(200);
    assertThat(transfer(reference, "1000000")).isEqualTo("LATE_PAYMENT");
    assertThat(state(guest, id)).isEqualTo("CANCELLED");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("0");
  }

  @Test
  @DisplayName("TT-09: Hết hạn giữ mà chưa trả tiền thì đơn và yêu cầu thanh toán hết hạn, khách được báo")
  void unpaidHoldExpires() throws Exception {
    var someone = customer();
    long type = roomType(hotel(), "1000000", 2, 1);
    long id = booked(someone, type, in, in.plusDays(1));
    pay(someone, id, "FULL").expect(201);
    holdRunsOut(id);
    expiryJob.run();
    var expired = detail(someone, id);
    assertThat(expired.<String>get("$.data.booking.status")).isEqualTo("EXPIRED");
    assertThat(expired.<String>get("$.data.payment.payments[0].status")).isEqualTo("EXPIRED");
    assertThat(expired.money("$.data.payment.dueAmount")).isEqualByComparingTo("0");
    assertThat(read(someone, "/api/v1/notifications/me").<List<Object>>get("$.data.items[*].type"))
        .contains("BOOKING_EXPIRED");
    book(guest, type, in, in.plusDays(1)).expect(201);
  }

  @Test
  @DisplayName("TT-10: Đơn đã xác nhận không bị hết hạn giữ phòng")
  void confirmedBookingsKeepTheirRoom() throws Exception {
    long hotel = hotel();
    long type = roomType(hotel, "1000000", 2, 1);
    long byDesk = booked(guest, type, in, in.plusDays(1));
    act(receptionist(hotel), byDesk, "confirm").expect(200);
    long byDeposit = booked(guest, type, in.plusDays(1), in.plusDays(2));
    paid(guest, byDeposit, "DEPOSIT");
    for (long id : new long[] {byDesk, byDeposit}) holdRunsOut(id);
    expiryJob.run();
    assertThat(state(guest, byDesk)).isEqualTo("CONFIRMED");
    assertThat(state(guest, byDeposit)).isEqualTo("CONFIRMED");
    book(guest, type, in, in.plusDays(1)).expect(409, "ROOM_NOT_AVAILABLE");
    book(guest, type, in.plusDays(1), in.plusDays(2)).expect(409, "ROOM_NOT_AVAILABLE");
  }

  @Test
  @DisplayName("TT-11: Một mã giao dịch ngân hàng chỉ ghi nhận cho một khoản")
  void aBankTransactionIsUsedOnce() throws Exception {
    long first = pay(guest, oneNight("1000000"), "FULL").expect(201).id("$.data.id");
    long booking = oneNight("1000000");
    long second = pay(guest, booking, "FULL").expect(201).id("$.data.id");
    String transaction = "{\"transaction\":\"FTNV" + next() + "\"}";
    send(admin, transaction, "/api/v1/payments/{id}/confirm", first).expect(200);
    send(admin, transaction, "/api/v1/payments/{id}/confirm", second).expect(409);
    assertThat(state(guest, booking)).isEqualTo("PENDING");
  }

  @Test
  @DisplayName("TT-12: Thông tin chuyển khoản chỉ hiện khi yêu cầu còn chờ")
  void transferDetailsDisappearOncePaid() throws Exception {
    var request = pay(guest, oneNight("1000000"), "FULL").expect(201);
    assertThat(request.<Object>get("$.data.transfer")).isNotNull();
    assertThat(transfer(request.<String>get("$.data.reference"), "1000000")).isEqualTo("APPLIED");
    var after = read(guest, "/api/v1/payments/{id}", request.id("$.data.id")).expect(200);
    assertThat(after.<String>get("$.data.status")).isEqualTo("PAID");
    assertThat(after.<Object>get("$.data.transfer")).isNull();
  }
}
