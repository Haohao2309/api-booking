package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.mock.web.MockHttpSession;

/**
 * People acting at the same moment, rules DT-xx. PostgreSQL only: H2 locks rows differently, so a
 * pass there would prove nothing. Each test repeats because one lucky order hides a race.
 */
@EnabledIfEnvironmentVariable(
    named = "TEST_DB_URL",
    matches = "jdbc:postgresql:.*",
    disabledReason = "Cần PostgreSQL: đặt TEST_DB_URL, xem docs/KIEM-THU.md")
class ConcurrencyBusinessTests extends BusinessTestSupport {
  private static final int PEOPLE = 8;

  private final List<MockHttpSession> guests = new ArrayList<>();
  private final LocalDate in = today().plusDays(10);

  @BeforeAll
  void people() throws Exception {
    for (int i = 0; i < PEOPLE; i++) guests.add(customer());
  }

  /** Runs every call at the same moment and returns the answers in order. */
  private static <T> List<T> together(List<Callable<T>> calls) throws Exception {
    var start = new CyclicBarrier(calls.size());
    try (var threads = Executors.newFixedThreadPool(calls.size())) {
      var running = new ArrayList<Future<T>>();
      for (var call : calls)
        running.add(
            threads.submit(
                () -> {
                  start.await(30, TimeUnit.SECONDS);
                  return call.call();
                }));
      var answers = new ArrayList<T>();
      for (var one : running) answers.add(one.get(60, TimeUnit.SECONDS));
      return answers;
    }
  }

  private static long count(List<Reply> replies, int status) {
    return replies.stream().filter(r -> r.status() == status).count();
  }

  private List<Reply> everyoneBooks(long type) throws Exception {
    var calls = new ArrayList<Callable<Reply>>();
    for (var guest : guests) calls.add(() -> book(guest, type, in, in.plusDays(2)));
    return together(calls);
  }

  @RepeatedTest(5)
  @DisplayName("DT-01: Tám khách cùng đặt phòng cuối cùng thì đúng một người được")
  void theLastRoomIsSoldOnce() throws Exception {
    var replies = everyoneBooks(roomType(hotel(), "1000000", 2, 1));
    assertThat(count(replies, 201)).isEqualTo(1);
    for (var refused : replies) if (refused.status() != 201) refused.expect(409, "ROOM_NOT_AVAILABLE");
  }

  @RepeatedTest(5)
  @DisplayName("DT-02: Tám khách cùng đặt ba phòng thì bán đúng ba phòng khác nhau")
  void everyRoomIsSoldAndNoneTwice() throws Exception {
    var replies = everyoneBooks(roomType(hotel(), "1000000", 2, 3));
    assertThat(count(replies, 201)).isEqualTo(3);
    assertThat(count(replies, 409)).isEqualTo(5);
    var sold = new ArrayList<String>();
    for (var reply : replies) if (reply.status() == 201) sold.add(reply.get("$.data.rooms[0].label"));
    assertThat(sold).doesNotHaveDuplicates();
  }

  @RepeatedTest(5)
  @DisplayName("DT-03: Bấm đặt nhiều lần cùng lúc với cùng khóa chỉ tạo một đơn")
  void oneKeyOneBooking() throws Exception {
    var guest = customer();
    long type = roomType(hotel(), "1000000", 2, 4);
    String key = key();
    String body = stay(type, in, in.plusDays(1), 1, 1, "");
    var replies = together(Collections.<Callable<Reply>>nCopies(4, () -> book(guest, key, body)));
    assertThat(count(replies, 201)).isEqualTo(1);
    // The others get the same booking, or are told that the key is in progress.
    for (var reply : replies)
      if (reply.status() != 200 && reply.status() != 201) reply.expect(409, "STATE_CONFLICT");
    assertThat(read(guest, "/api/v1/bookings/me").id("$.data.totalItems")).isEqualTo(1);
  }

  @RepeatedTest(5)
  @DisplayName("DT-04: Ngân hàng báo cùng một giao dịch nhiều lần cùng lúc chỉ ghi tiền một lần")
  void oneTransferIsRecordedOnce() throws Exception {
    var guest = guests.getFirst();
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    String reference = pay(guest, id, "FULL").expect(201).get("$.data.reference");
    long event = next();
    var results =
        together(Collections.<Callable<String>>nCopies(4, () -> transfer(event, reference, "1000000")));
    assertThat(results).containsOnlyOnce("APPLIED");
    assertThat(results).containsOnly("APPLIED", "DUPLICATE_EVENT");
    assertThat(detail(guest, id).money("$.data.payment.paidAmount")).isEqualByComparingTo("1000000");
  }

  @RepeatedTest(5)
  @DisplayName("DT-05: Hai nhân viên cùng xác nhận một đơn thì chỉ một người thành công")
  void oneConfirmationWins() throws Exception {
    long hotel = hotel();
    var first = receptionist(hotel);
    var second = receptionist(hotel);
    long id = booked(guests.getFirst(), roomType(hotel, "1000000", 2, 1), in, in.plusDays(1));
    var replies =
        together(List.<Callable<Reply>>of(() -> act(first, id, "confirm"), () -> act(second, id, "confirm")));
    assertThat(count(replies, 200)).isEqualTo(1);
    assertThat(count(replies, 409)).isEqualTo(1);
  }

  @RepeatedTest(5)
  @DisplayName("DT-06: Khách hủy đúng lúc tiền về thì tiền luôn có đường hoàn lại")
  void moneyIsNeverLostWhenCancelMeetsPayment() throws Exception {
    var guest = guests.getFirst();
    long id = booked(guest, roomType(hotel(), "1000000", 2, 1), in, in.plusDays(1));
    String reference = pay(guest, id, "FULL").expect(201).get("$.data.reference");
    var answers =
        together(
            List.<Callable<Object>>of(() -> cancel(guest, id).expect(200), () -> transfer(reference, "1000000")));
    var after = detail(guest, id);
    assertThat(after.<String>get("$.data.booking.status")).isEqualTo("CANCELLED");
    // Paid first: the cancellation opened a refund. Cancelled first: the money waits for review.
    if (answers.get(1).equals("APPLIED"))
      assertThat(after.money("$.data.payment.refundAmount")).isEqualByComparingTo("1000000");
    else assertThat(answers.get(1)).isEqualTo("LATE_PAYMENT");
  }

  @RepeatedTest(5)
  @DisplayName("DT-07: Hai đơn cùng đổi sang đêm trống cuối cùng thì chỉ một đơn đổi được")
  void oneStayTakesTheLastNight() throws Exception {
    long type = roomType(hotel(), "1000000", 2, 1);
    long first = booked(guests.get(0), type, in, in.plusDays(1));
    long second = booked(guests.get(1), type, in.plusDays(2), in.plusDays(3));
    // Both want the free night in between.
    var replies =
        together(
            List.<Callable<Reply>>of(
                () -> changeDates(guests.get(0), first, in, in.plusDays(2)),
                () -> changeDates(guests.get(1), second, in.plusDays(1), in.plusDays(3))));
    assertThat(count(replies, 200)).isEqualTo(1);
    assertThat(count(replies, 409)).isEqualTo(1);
  }
}
