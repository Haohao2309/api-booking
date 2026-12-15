package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.api_booking.service.BookingService;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * VietQR payment: request (full or deposit), bank webhook confirms the booking, unpaid holds
 * expire, late transfers are kept for review, and cancelling a paid booking opens a refund.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_payment;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentApiTests {
  static final String KEY = "test-webhook-key";

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired BookingService bookingService;

  long hotel;
  long single;
  long family;
  MockHttpSession guest;
  MockHttpSession other;
  MockHttpSession reception;
  final AtomicLong events = new AtomicLong(1000);
  final LocalDate today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));

  private long insert(String sql, Object... args) {
    var key = new GeneratedKeyHolder();
    db.update(
        c -> {
          var s = c.prepareStatement(sql, new String[] {"id"});
          for (int i = 0; i < args.length; i++) s.setObject(i + 1, args[i]);
          return s;
        },
        key);
    return key.getKey().longValue();
  }

  private ResultActions json(MockHttpServletRequestBuilder request, MockHttpSession session, String body)
      throws Exception {
    if (session != null) request.session(session);
    return mvc.perform(request.with(csrf()).contentType("application/json").content(body));
  }

  private MockHttpSession account(String email, String role) throws Exception {
    json(
            post("/api/v1/auth/register"),
            null,
            "{\"fullName\":\"Người " + email + "\",\"email\":\"" + email
                + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}")
        .andExpect(status().isCreated());
    if (!role.equals("CUSTOMER")) {
      long id = db.queryForObject("select id from app_users where email=?", Long.class, email);
      db.update("update app_users set role=? where id=?", role, id);
      db.update("delete from user_roles where user_id=?", id);
      db.update("insert into user_roles(user_id,role_id) select ?,id from roles where name=?", id, role);
      // Receptionists work for assigned hotels only: assign every hotel of this test database.
      if (role.equals("RECEPTIONIST"))
        db.update("insert into staff_hotels(user_id,hotel_id) select ?,id from hotels", id);
    }
    return (MockHttpSession)
        json(post("/api/v1/auth/login"), null, "{\"email\":\"" + email + "\",\"password\":\"password-1\"}")
            .andExpect(status().isOk())
            .andReturn()
            .getRequest()
            .getSession(false);
  }

  @BeforeAll
  void seed() throws Exception {
    hotel =
        insert(
            "insert into hotels(name,address,city,contact_email,phone,timezone,check_in_time,check_out_time)"
                + " values(?,?,?,?,?,?,?,?)",
            "Khách sạn Thanh Toán", "3 Đường Thử", "Đà Nẵng", "lienhe@example.test", "0236123456",
            "Asia/Ho_Chi_Minh", java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
    single = type("Đơn", "1450000");
    family = type("Gia đình", "1000000");
    room("TT-101", single);
    room("TT-201", family);
    room("TT-202", family);
    guest = account("pay-guest@example.test", "CUSTOMER");
    other = account("pay-other@example.test", "CUSTOMER");
    reception = account("pay-reception@example.test", "RECEPTIONIST");
  }

  private long type(String name, String price) {
    return insert(
        "insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,2,?,true)",
        hotel, name, new BigDecimal(price));
  }

  private void room(String code, long type) {
    insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,false,?)",
        code, "Phòng " + code, "LEGACY", new BigDecimal("1"), 2, type);
  }

  private long book(MockHttpSession who, long type, LocalDate in, LocalDate out) throws Exception {
    var result =
        json(
                post("/api/v1/bookings").header("Idempotency-Key", "key-" + UUID.randomUUID()),
                who,
                "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out
                    + "\",\"guests\":1,\"rooms\":1}")
            .andExpect(status().isCreated())
            .andReturn();
    return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.booking.id")).longValue();
  }

  private ResultActions pay(long booking, String option, String key, MockHttpSession who) throws Exception {
    return json(post("/api/v1/bookings/{id}/payments", booking).header("Idempotency-Key", key), who,
        "{\"option\":\"" + option + "\"}");
  }

  private String reference(ResultActions result) throws Exception {
    return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.data.reference");
  }

  private ResultActions webhook(String key, String content, String amount) throws Exception {
    return webhook(key, events.incrementAndGet(), content, amount);
  }

  private ResultActions webhook(String key, long event, String content, String amount) throws Exception {
    return mvc.perform(
        post("/api/v1/payments/bank-transfers/webhook")
            .header("Authorization", "Apikey " + key)
            .contentType("application/json")
            .content("{\"id\":" + event + ",\"gateway\":\"Vietcombank\",\"accountNumber\":\"0071001234567\","
                + "\"content\":\"" + content + "\",\"transferType\":\"in\",\"transferAmount\":" + amount
                + ",\"referenceCode\":\"FT" + event + "\"}"));
  }

  private String state(long id) {
    return db.queryForObject("select status from bookings where id=?", String.class, id);
  }

  @Test
  void fullTransferConfirmsTheBookingAndCancellingOpensARefund() throws Exception {
    long id = book(guest, single, today.plusDays(10), today.plusDays(12));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.actions").value(Matchers.contains("PAY", "CANCEL", "CHANGE_DATES")))
        .andExpect(jsonPath("$.data.payment.holdExpiresAt").isNotEmpty())
        .andExpect(jsonPath("$.data.payment.onlinePaymentAvailable").value(true))
        .andExpect(jsonPath("$.data.payment.depositAmount").value(870000))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(2900000));

    // Only the owner, only a customer.
    pay(id, "FULL", "pay-key-other", other).andExpect(status().isNotFound());
    pay(id, "FULL", "pay-key-desk1", reception).andExpect(status().isForbidden());
    pay(id, "HALF", "pay-key-bad01", guest).andExpect(status().isBadRequest());

    var started =
        pay(id, "FULL", "pay-key-full1", guest)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.amount").value(2900000))
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andExpect(jsonPath("$.data.transfer.accountNumber").value("0071001234567"))
            .andExpect(jsonPath("$.data.transfer.qrPayload").value(Matchers.startsWith("000201010212")));
    String ref = reference(started);
    assertThat(ref).matches("WBOTT[A-Z0-9]{8}");
    // Same key: same request, nothing new.
    pay(id, "FULL", "pay-key-full1", guest)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.reference").value(ref));
    long paymentId = db.queryForObject("select id from payments where merchant_reference=?", Long.class, ref);
    mvc.perform(get("/api/v1/payments/{id}", paymentId).session(other)).andExpect(status().isNotFound());

    // Wrong key, then a transfer of the right amount.
    webhook("wrong-key", "CK " + ref, "2900000").andExpect(status().isUnauthorized());
    assertThat(state(id)).isEqualTo("PENDING");
    long event = events.incrementAndGet();
    webhook(KEY, event, "MBVCB.123 " + ref.toLowerCase() + " thanh toan", "2900000")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.result").value("APPLIED"));
    webhook(KEY, event, ref, "2900000").andExpect(jsonPath("$.data.result").value("DUPLICATE_EVENT"));
    assertThat(state(id)).isEqualTo("CONFIRMED");
    assertThat(db.queryForObject(
            "select count(*) from room_inventory i join booking_rooms br on br.id=i.booking_room_id"
                + " where br.booking_id=? and i.state='BOOKED'", Long.class, id))
        .isEqualTo(2);
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.payment.paidAmount").value(2900000))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(0))
        .andExpect(jsonPath("$.data.payment.holdExpiresAt").doesNotExist())
        .andExpect(jsonPath("$.data.actions").value(Matchers.contains("CANCEL", "CHANGE_DATES")));
    pay(id, "FULL", "pay-key-again", guest).andExpect(status().isConflict());

    // Cancel before the free-cancellation deadline: full refund is opened.
    json(post("/api/v1/bookings/{id}/cancel", id), guest, "{\"reason\":\"Đổi kế hoạch\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.payment.refunds[0].amount").value(2900000))
        .andExpect(jsonPath("$.data.payment.refunds[0].status").value("PENDING"))
        .andExpect(jsonPath("$.data.payment.refundAmount").value(2900000));
    assertThat(db.queryForList(
            "select template_code from notifications n join email_templates t on t.id=n.template_id"
                + " where n.booking_id=? order by n.id", String.class, id))
        .containsExactly("BOOKING_CREATED", "PAYMENT_RECEIVED", "REFUND_REQUESTED", "BOOKING_CANCELLED");
  }

  @Test
  void depositAndWrongAmount() throws Exception {
    long id = book(guest, family, today.plusDays(20), today.plusDays(21));
    String ref =
        reference(
            pay(id, "DEPOSIT", "pay-key-dep01", guest)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.amount").value(300000)));
    webhook(KEY, ref, "200000").andExpect(jsonPath("$.data.result").value("AMOUNT_MISMATCH"));
    assertThat(state(id)).isEqualTo("PENDING");
    webhook(KEY, ref, "300000").andExpect(jsonPath("$.data.result").value("APPLIED"));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.booking.status").value("CONFIRMED"))
        .andExpect(jsonPath("$.data.payment.paidAmount").value(300000))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(700000));
    webhook(KEY, "khong co ma", "300000").andExpect(jsonPath("$.data.result").value("UNKNOWN_REFERENCE"));
  }

  @Test
  void unpaidHoldExpiresAndALateTransferIsKeptForReview() throws Exception {
    LocalDate in = today.plusDays(40);
    long id = book(guest, single, in, in.plusDays(1));
    String ref = reference(pay(id, "FULL", "pay-key-late1", guest).andExpect(status().isCreated()));
    db.update("update bookings set hold_expires_at=dateadd('MINUTE',-1,current_timestamp) where id=?", id);
    db.update(
        "update room_inventory set hold_expires_at=dateadd('MINUTE',-1,current_timestamp) where"
            + " booking_room_id in(select id from booking_rooms where booking_id=?)", id);
    pay(id, "FULL", "pay-key-late2", guest).andExpect(status().isConflict());

    // Someone else takes the freed room before the expiry job runs.
    long next = book(other, single, in, in.plusDays(1));
    assertThat(bookingService.expire(id)).isTrue();
    assertThat(state(id)).isEqualTo("EXPIRED");
    assertThat(state(next)).isEqualTo("PENDING");

    webhook(KEY, ref, "1450000").andExpect(jsonPath("$.data.result").value("LATE_PAYMENT"));
    assertThat(db.queryForObject(
            "select applied_to_booking from payments where merchant_reference=?", Boolean.class, ref))
        .isFalse();
    assertThat(state(id)).isEqualTo("EXPIRED");
  }

  @Test
  void paidBookingPastTheFreeCancellationDeadlineNeedsTheHotel() throws Exception {
    long id = book(guest, family, today.plusDays(60), today.plusDays(61));
    String ref = reference(pay(id, "FULL", "pay-key-dead1", guest));
    webhook(KEY, ref, "1000000").andExpect(jsonPath("$.data.result").value("APPLIED"));
    db.update("update bookings set free_cancel_until=dateadd('HOUR',-1,current_timestamp) where id=?", id);
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.actions").isEmpty());
    json(post("/api/v1/bookings/{id}/cancel", id), guest, "{}")
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value(Matchers.containsString("quá hạn hủy miễn phí")));
    // The hotel can still cancel; the refund is opened.
    json(post("/api/v1/bookings/{id}/cancel", id), reception, "{\"reason\":\"Khách báo ốm\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.payment.refunds[0].amount").value(1000000));
  }

  @Test
  void qrPayloadChecksum() {
    // CRC-16/CCITT-FALSE check value.
    assertThat(com.example.api_booking.service.VietQr.payload("970436", "0071001234567",
            new BigDecimal("2900000.00"), "WBOTTABCDEFGH"))
        .startsWith("00020101021238570010A00000072701270006970436011300710012345670208QRIBFTTA"
            + "5303704540729000005802VN62170813WBOTTABCDEFGH6304")
        .hasSize(4 + "00020101021238570010A00000072701270006970436011300710012345670208QRIBFTTA5303704540729000005802VN62170813WBOTTABCDEFGH6304".length());
  }
}
