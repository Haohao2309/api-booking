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
 * Changing stay dates (refund or extra to pay), paying the balance, in-app notifications and the
 * hotel contact printed on the confirmation.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_stay_change;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StayChangeApiTests {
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
            "Khách sạn Đổi Ngày", "3 Đường Thử", "Đà Nẵng", "lienhe@example.test", "0236123456",
            "Asia/Ho_Chi_Minh", java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
    single = type("Đơn", "1450000");
    family = type("Gia đình", "1000000");
    room("DN-101", single);
    room("DN-201", family);
    room("DN-202", family);
    guest = account("stay-guest@example.test", "CUSTOMER");
    other = account("stay-other@example.test", "CUSTOMER");
    reception = account("stay-reception@example.test", "RECEPTIONIST");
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

  private long payFull(long booking, String option, String amount) throws Exception {
    String ref = reference(pay(booking, option, "stay-key-" + UUID.randomUUID(), guest).andExpect(status().isCreated()));
    webhook(KEY, ref, amount).andExpect(jsonPath("$.data.result").value("APPLIED"));
    return db.queryForObject("select id from payments where merchant_reference=?", Long.class, ref);
  }

  private ResultActions change(long id, MockHttpSession who, LocalDate in, LocalDate out) throws Exception {
    return json(post("/api/v1/bookings/{id}/change-dates", id), who, "{\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out + "\"}");
  }

  @Test
  void shorterStayRefundsTheDifferenceAndCancelRefundsTheRest() throws Exception {
    LocalDate in = today.plusDays(10);
    long id = book(guest, family, in, in.plusDays(3));
    payFull(id, "FULL", "3000000");
    mvc.perform(get("/api/v1/bookings/{id}/change-quote", id).param("checkIn", in.toString()).param("checkOut", in.plusDays(2).toString()).session(guest))
        .andExpect(jsonPath("$.data.newTotal").value(2000000))
        .andExpect(jsonPath("$.data.refundAmount").value(1000000))
        .andExpect(jsonPath("$.data.extraToPay").value(0))
        .andExpect(jsonPath("$.data.available").value(true));
    change(id, other, in, in.plusDays(2)).andExpect(status().isNotFound());
    change(id, guest, in, in.plusDays(2))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.checkOut").value(in.plusDays(2).toString()))
        .andExpect(jsonPath("$.data.booking.totalPrice").value(2000000.0))
        .andExpect(jsonPath("$.data.payment.refunds[0].amount").value(1000000))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(0));
    assertThat(db.queryForObject(
            "select count(*) from room_inventory i join booking_rooms br on br.id=i.booking_room_id where br.booking_id=? and i.state='BOOKED'",
            Long.class, id)).isEqualTo(2);
    // The freed night can be sold again.
    book(other, family, in.plusDays(2), in.plusDays(3));
    // Cancelling refunds what is left of the same payment.
    json(post("/api/v1/bookings/{id}/cancel", id), guest, "{}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.payment.refundAmount").value(3000000));
  }

  @Test
  void longerStayLeavesABalanceToPay() throws Exception {
    LocalDate in = today.plusDays(30);
    long id = book(guest, single, in, in.plusDays(1));
    payFull(id, "DEPOSIT", "435000");
    change(id, guest, in, in.plusDays(2))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.totalPrice").value(2900000.0))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(2465000))
        .andExpect(jsonPath("$.data.actions").value(Matchers.hasItem("PAY_BALANCE")));
    pay(id, "FULL", "stay-key-full-again", guest).andExpect(status().isConflict());
    var balance = pay(id, "BALANCE", "stay-key-balance", guest)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.amount").value(2465000))
        .andExpect(jsonPath("$.data.expiresAt").doesNotExist());
    webhook(KEY, reference(balance), "2465000").andExpect(jsonPath("$.data.result").value("APPLIED"));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.payment.dueAmount").value(0))
        .andExpect(jsonPath("$.data.actions").value(Matchers.not(Matchers.hasItem("PAY_BALANCE"))));
    pay(id, "BALANCE", "stay-key-balance-2", guest).andExpect(status().isConflict());
  }

  @Test
  void fullDatesDeadlineAndStaff() throws Exception {
    LocalDate in = today.plusDays(50);
    long id = book(guest, single, in, in.plusDays(1));
    book(other, single, in.plusDays(1), in.plusDays(2));
    mvc.perform(get("/api/v1/bookings/{id}/change-quote", id).param("checkIn", in.toString()).param("checkOut", in.plusDays(2).toString()).session(guest))
        .andExpect(jsonPath("$.data.available").value(false));
    change(id, guest, in, in.plusDays(2)).andExpect(status().isConflict()).andExpect(jsonPath("$.data.code").value("ROOM_NOT_AVAILABLE"));
    change(id, guest, today.minusDays(1), today).andExpect(status().isBadRequest());
    // Past the free-cancellation deadline only the hotel can move the stay.
    db.update("update bookings set free_cancel_until=dateadd('HOUR',-1,current_timestamp) where id=?", id);
    change(id, guest, in.plusDays(5), in.plusDays(6)).andExpect(status().isConflict());
    change(id, reception, in.plusDays(5), in.plusDays(6))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.checkIn").value(in.plusDays(5).toString()));
    assertThat(db.queryForObject(
            "select count(*) from audit_events where action='BOOKING_DATES_CHANGED_BY_STAFF' and target_id=?", Long.class, id))
        .isEqualTo(1);
  }

  @Test
  void inboxAndHotelContact() throws Exception {
    long id = book(guest, single, today.plusDays(70), today.plusDays(71));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(guest))
        .andExpect(jsonPath("$.data.hotel.name").value("Khách sạn Đổi Ngày"))
        .andExpect(jsonPath("$.data.hotel.phone").value("0236123456"));
    var list = mvc.perform(get("/api/v1/notifications/me").session(guest))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.items[0].bookingId").value(id))
        .andExpect(jsonPath("$.data.items[0].type").value("BOOKING_CREATED"))
        .andReturn();
    long note = ((Number) JsonPath.read(list.getResponse().getContentAsString(), "$.data.items[0].id")).longValue();
    long before = ((Number) JsonPath.read(mvc.perform(get("/api/v1/notifications/me/unread-count").session(guest))
        .andReturn().getResponse().getContentAsString(), "$.data.count")).longValue();
    assertThat(before).isPositive();
    json(post("/api/v1/notifications/{id}/read", note), other, "{}").andExpect(status().isNotFound());
    json(post("/api/v1/notifications/{id}/read", note), guest, "{}").andExpect(status().isOk());
    mvc.perform(get("/api/v1/notifications/me/unread-count").session(guest)).andExpect(jsonPath("$.data.count").value(before - 1));
    json(post("/api/v1/notifications/me/read-all"), guest, "{}").andExpect(status().isOk());
    mvc.perform(get("/api/v1/notifications/me").param("unread", "true").session(guest)).andExpect(jsonPath("$.data.totalItems").value(0));
    mvc.perform(get("/api/v1/notifications/me").session(reception)).andExpect(status().isForbidden());
  }
}
