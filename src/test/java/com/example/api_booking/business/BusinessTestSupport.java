package com.example.api_booking.business;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.example.api_booking.service.BookingExpiryJob;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Time;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Tests written from the business rules in docs/NGHIEP-VU-VA-TEST.md (how: docs/QUY-TRINH-VIET-TEST.md).
 * They act and check through the API; SQL only prepares what the API cannot, such as time passing.
 * Runs on H2, or on an empty PostgreSQL database given by TEST_DB_URL.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:booking_business;MODE=PostgreSQL;DB_CLOSE_DELAY=-1}")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
abstract class BusinessTestSupport {
  static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final AtomicLong SEQUENCE = new AtomicLong();

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired BookingExpiryJob expiryJob;

  /** One API answer. */
  record Reply(int status, String body) {
    <T> T get(String path) {
      return JsonPath.read(body, path);
    }

    long id(String path) {
      return this.<Number>get(path).longValue();
    }

    BigDecimal money(String path) {
      return new BigDecimal(this.<Object>get(path).toString());
    }

    Instant time(String path) {
      return OffsetDateTime.parse(this.<String>get(path)).toInstant();
    }

    Reply expect(int expected) {
      assertThat(status).as(body).isEqualTo(expected);
      return this;
    }

    Reply expect(int expected, String code) {
      expect(expected);
      assertThat(this.<String>get("$.data.code")).isEqualTo(code);
      return this;
    }
  }

  static LocalDate today() {
    return LocalDate.now(VIETNAM);
  }

  static long next() {
    return SEQUENCE.incrementAndGet();
  }

  static String key() {
    return "key-" + UUID.randomUUID();
  }

  // ---- Calls

  Reply call(MockHttpServletRequestBuilder request, MockHttpSession who) throws Exception {
    if (who != null) request.session(who);
    var response = mvc.perform(request.with(csrf())).andReturn().getResponse();
    return new Reply(response.getStatus(), response.getContentAsString(StandardCharsets.UTF_8));
  }

  Reply read(MockHttpSession who, String url, Object... args) throws Exception {
    return call(get(url, args), who);
  }

  Reply send(MockHttpSession who, String body, String url, Object... args) throws Exception {
    return call(post(url, args).contentType("application/json").content(body), who);
  }

  // ---- Accounts

  MockHttpSession customer() throws Exception {
    return account("CUSTOMER");
  }

  MockHttpSession admin() throws Exception {
    return account("ADMIN");
  }

  /** A receptionist assigned to exactly these hotels. */
  MockHttpSession receptionist(long... hotels) throws Exception {
    var session = account("RECEPTIONIST");
    long id = read(session, "/api/v1/users/me").expect(200).id("$.data.id");
    for (long hotel : hotels) db.update("insert into staff_hotels(user_id,hotel_id) values(?,?)", id, hotel);
    return session;
  }

  private MockHttpSession account(String role) throws Exception {
    String email = role.toLowerCase() + next() + "@business.test";
    send(
            null,
            "{\"fullName\":\"Người Thử\",\"email\":\"" + email
                + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}",
            "/api/v1/auth/register")
        .expect(201);
    if (!role.equals("CUSTOMER")) {
      long id = db.queryForObject("select id from app_users where email=?", Long.class, email);
      db.update("update app_users set role=? where id=?", role, id);
      db.update("delete from user_roles where user_id=?", id);
      db.update("insert into user_roles(user_id,role_id) select ?,id from roles where name=?", id, role);
    }
    var login =
        mvc.perform(
                post("/api/v1/auth/login")
                    .with(csrf())
                    .contentType("application/json")
                    .content("{\"email\":\"" + email + "\",\"password\":\"password-1\"}"))
            .andReturn();
    assertThat(login.getResponse().getStatus()).isEqualTo(200);
    return (MockHttpSession) login.getRequest().getSession(false);
  }

  // ---- Catalog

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

  /** A hotel whose guests arrive from 14:00, Vietnam time. */
  long hotel() {
    return hotel("14:00");
  }

  long hotel(String checkInTime) {
    return insert(
        "insert into hotels(name,address,city,contact_email,phone,timezone,check_in_time,check_out_time)"
            + " values(?,?,?,?,?,?,?,?)",
        "Khách sạn " + next(), "1 Đường Thử", "Huế", "lienhe@business.test", "0234123456",
        VIETNAM.getId(), Time.valueOf(LocalTime.parse(checkInTime)), Time.valueOf("12:00:00"));
  }

  /** A room type on sale with this many rooms. */
  long roomType(long hotel, String price, int capacity, int rooms) {
    long type =
        insert(
            "insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,?,?,true)",
            hotel, "Loại " + next(), capacity, new BigDecimal(price));
    for (int i = 0; i < rooms; i++) {
      String code = "NV-" + next();
      insert(
          "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,'LEGACY',1,1,false,?)",
          code, "Phòng " + code, type);
    }
    return type;
  }

  long service(long hotel, String price, boolean active) {
    return insert(
        "insert into hotel_services(hotel_id,name,unit_price,unit,active) values(?,?,?,'suất',?)",
        hotel, "Dịch vụ " + next(), new BigDecimal(price), active);
  }

  // ---- Booking

  /** Booking body; {@code extra} is more JSON fields, starting with a comma. */
  static String stay(long type, LocalDate in, LocalDate out, int guests, int rooms, String extra) {
    return "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out + "\",\"guests\":"
        + guests + ",\"rooms\":" + rooms + extra + "}";
  }

  Reply book(MockHttpSession who, String key, String body) throws Exception {
    return call(
        post("/api/v1/bookings").header("Idempotency-Key", key).contentType("application/json").content(body), who);
  }

  /** One guest, one room. */
  Reply book(MockHttpSession who, long type, LocalDate in, LocalDate out) throws Exception {
    return book(who, key(), stay(type, in, out, 1, 1, ""));
  }

  long booked(MockHttpSession who, long type, LocalDate in, LocalDate out) throws Exception {
    return book(who, type, in, out).expect(201).id("$.data.booking.id");
  }

  Reply detail(MockHttpSession who, long booking) throws Exception {
    return read(who, "/api/v1/bookings/{id}", booking);
  }

  String state(MockHttpSession who, long booking) throws Exception {
    return detail(who, booking).expect(200).get("$.data.booking.status");
  }

  Reply act(MockHttpSession who, long booking, String action) throws Exception {
    return send(who, "{}", "/api/v1/bookings/{id}/" + action, booking);
  }

  Reply cancel(MockHttpSession who, long booking) throws Exception {
    return send(who, "{\"reason\":\"Đổi kế hoạch\"}", "/api/v1/bookings/{id}/cancel", booking);
  }

  Reply changeDates(MockHttpSession who, long booking, LocalDate in, LocalDate out) throws Exception {
    return send(who, "{\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out + "\"}",
        "/api/v1/bookings/{id}/change-dates", booking);
  }

  /** Lets the hold of an unpaid booking run out. */
  void holdRunsOut(long booking) {
    var past = Timestamp.from(Instant.now().minusSeconds(60));
    db.update("update bookings set hold_expires_at=? where id=?", past, booking);
    db.update(
        "update room_inventory set hold_expires_at=? where state='HELD' and booking_room_id in"
            + " (select id from booking_rooms where booking_id=?)",
        past, booking);
  }

  // ---- Money

  Reply pay(MockHttpSession who, long booking, String option) throws Exception {
    return call(
        post("/api/v1/bookings/{id}/payments", booking)
            .header("Idempotency-Key", key())
            .contentType("application/json")
            .content("{\"option\":\"" + option + "\"}"),
        who);
  }

  /** Money reaches the hotel's account; answers how the system recorded it. */
  String transfer(String reference, String amount) throws Exception {
    return transfer(next(), reference, amount);
  }

  String transfer(long event, String reference, String amount) throws Exception {
    return bank(event, "0071001234567", "", "CK " + reference, "in", amount);
  }

  String bank(long event, String account, String code, String content, String direction, String amount)
      throws Exception {
    return call(
            post("/api/v1/payments/bank-transfers/webhook")
                .header("Authorization", "Apikey test-webhook-key")
                .contentType("application/json")
                .content(
                    "{\"id\":" + event + ",\"accountNumber\":\"" + account + "\",\"code\":\"" + code
                        + "\",\"content\":\"" + content + "\",\"transferType\":\"" + direction
                        + "\",\"transferAmount\":" + amount + ",\"referenceCode\":\"FT" + event + "\"}"),
            null)
        .expect(200)
        .get("$.data.result");
  }

  /** Requests a payment and transfers exactly the requested amount. */
  void paid(MockHttpSession who, long booking, String option) throws Exception {
    var request = pay(who, booking, option).expect(201);
    assertThat(transfer(request.<String>get("$.data.reference"), request.money("$.data.amount").toPlainString()))
        .isEqualTo("APPLIED");
  }
}
