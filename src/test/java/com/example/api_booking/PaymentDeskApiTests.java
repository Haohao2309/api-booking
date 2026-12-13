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
 * Reconciliation desk: staff list payments and refunds; only ADMIN records a missed transfer,
 * refunds money that could not be applied and completes refunds.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_payment_desk;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PaymentDeskApiTests {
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
  MockHttpSession admin;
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
            "Khách sạn Đối Soát", "3 Đường Thử", "Đà Nẵng", "lienhe@example.test", "0236123456",
            "Asia/Ho_Chi_Minh", java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
    single = type("Đơn", "1450000");
    family = type("Gia đình", "1000000");
    room("DS-101", single);
    room("DS-201", family);
    room("DS-202", family);
    guest = account("desk-guest@example.test", "CUSTOMER");
    other = account("desk-other@example.test", "CUSTOMER");
    reception = account("desk-reception@example.test", "RECEPTIONIST");
    admin = account("desk-admin@example.test", "ADMIN");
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

  private long paymentId(String ref) {
    return db.queryForObject("select id from payments where merchant_reference=?", Long.class, ref);
  }

  @Test
  void latePaymentIsRefundedByAnAdmin() throws Exception {
    LocalDate in = today.plusDays(15);
    long id = book(guest, single, in, in.plusDays(1));
    String ref = reference(pay(id, "FULL", "desk-key-late", guest).andExpect(status().isCreated()));
    db.update("update bookings set hold_expires_at=dateadd('MINUTE',-1,current_timestamp) where id=?", id);
    db.update(
        "update room_inventory set hold_expires_at=dateadd('MINUTE',-1,current_timestamp) where"
            + " booking_room_id in(select id from booking_rooms where booking_id=?)", id);
    book(other, single, in, in.plusDays(1));
    bookingService.expire(id);
    webhook(KEY, ref, "1450000").andExpect(jsonPath("$.data.result").value("LATE_PAYMENT"));
    long payment = paymentId(ref);

    mvc.perform(get("/api/v1/payments").param("review", "true").param("q", ref).session(reception))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.totalItems").value(1))
        .andExpect(jsonPath("$.data.items[0].reviewReason").value("LATE_PAYMENT"))
        .andExpect(jsonPath("$.data.items[0].applied").value(false))
        .andExpect(jsonPath("$.data.items[0].bookingStatus").value("EXPIRED"));
    json(post("/api/v1/payments/{id}/refund", payment), reception, "{\"reason\":\"Tiền tới muộn\"}")
        .andExpect(status().isForbidden());
    json(post("/api/v1/payments/{id}/refund", payment), admin, "{}").andExpect(status().isBadRequest());
    json(post("/api/v1/payments/{id}/refund", payment), admin, "{\"reason\":\"Tiền tới muộn\"}")
        .andExpect(status().isOk());
    json(post("/api/v1/payments/{id}/refund", payment), admin, "{\"reason\":\"Lần nữa\"}")
        .andExpect(status().isConflict());
    mvc.perform(get("/api/v1/payments").param("review", "true").param("q", ref).session(admin))
        .andExpect(jsonPath("$.data.totalItems").value(0));

    var refunds =
        mvc.perform(get("/api/v1/refunds").param("status", "PENDING").session(reception))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[?(@.paymentReference=='" + ref + "')].amount")
                .value(Matchers.contains(1450000.0)))
            .andReturn();
    long refund =
        db.queryForObject("select id from refunds where payment_id=?", Long.class, payment);
    assertThat(refunds.getResponse().getContentAsString()).contains("\"id\":" + refund);
    json(post("/api/v1/refunds/{id}/complete", refund), reception, "{\"reference\":\"FT999\"}")
        .andExpect(status().isForbidden());
    json(post("/api/v1/refunds/{id}/complete", refund), admin, "{\"reference\":\"<script>\"}")
        .andExpect(status().isBadRequest());
    json(post("/api/v1/refunds/{id}/complete", refund), admin, "{\"reference\":\"FT26120599\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.status").value("REFUNDED"))
        .andExpect(jsonPath("$.data.reference").value("FT26120599"));
    json(post("/api/v1/refunds/{id}/complete", refund), admin, "{\"reference\":\"FT26120599\"}")
        .andExpect(status().isConflict());
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.payment.refunds[0].status").value("REFUNDED"));
    assertThat(db.queryForObject(
            "select count(*) from notifications n join email_templates t on t.id=n.template_id"
                + " where n.booking_id=? and t.template_code='REFUND_COMPLETED'", Long.class, id))
        .isEqualTo(1);
  }

  @Test
  void adminRecordsATransferTheWebhookMissed() throws Exception {
    long id = book(guest, family, today.plusDays(25), today.plusDays(27));
    long payment = paymentId(reference(pay(id, "DEPOSIT", "desk-key-manual", guest)));
    json(post("/api/v1/payments/{id}/confirm", payment), reception, "{\"transaction\":\"FT1\"}")
        .andExpect(status().isForbidden());
    json(post("/api/v1/payments/{id}/confirm", payment), admin, "{\"transaction\":\"FT 2612 0501\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.result").value("APPLIED"))
        .andExpect(jsonPath("$.data.payment.status").value("PAID"))
        .andExpect(jsonPath("$.data.payment.bookingStatus").value("CONFIRMED"));
    json(post("/api/v1/payments/{id}/confirm", payment), admin, "{\"transaction\":\"FT3\"}")
        .andExpect(status().isConflict());
    // Applied money is refunded by cancelling the booking, not from the desk.
    json(post("/api/v1/payments/{id}/refund", payment), admin, "{\"reason\":\"Thử\"}")
        .andExpect(status().isConflict());
    assertThat(db.queryForObject(
            "select count(*) from audit_events where action='PAYMENT_CONFIRMED_MANUALLY' and target_id=?",
            Long.class, payment))
        .isEqualTo(1);
  }

  @Test
  void customersCannotUseTheDesk() throws Exception {
    mvc.perform(get("/api/v1/payments").session(guest)).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/refunds").session(guest)).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/payments")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/payments").param("status", "LOST").session(admin))
        .andExpect(status().isBadRequest());
    json(post("/api/v1/payments/1/confirm"), guest, "{\"transaction\":\"FT1\"}")
        .andExpect(status().isForbidden());
    json(post("/api/v1/refunds/1/complete"), guest, "{\"reference\":\"FT1\"}")
        .andExpect(status().isForbidden());
  }
}
