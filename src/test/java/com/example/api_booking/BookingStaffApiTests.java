package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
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
 * Reception desk: list every booking, confirm, check in on the stay dates, check out (freeing
 * the remaining nights), cancel with a reason. One hotel with one Deluxe room so each step shows
 * up in availability.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_staff;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingStaffApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  long hotel;
  long deluxe;
  long suite;
  MockHttpSession guest;
  MockHttpSession reception;
  MockHttpSession admin;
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
            "Khách sạn Lễ Tân", "2 Đường Thử", "Huế", "lienhe@example.test", "0234123456",
            "Asia/Ho_Chi_Minh", java.sql.Time.valueOf("00:00:00"), java.sql.Time.valueOf("12:00:00"));
    deluxe = type("Deluxe");
    suite = type("Suite");
    insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,false,?)",
        "LT-101", "Phòng 101", "LEGACY", new BigDecimal("1"), 1, deluxe);
    insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,false,?)",
        "LT-301", "Phòng 301", "LEGACY", new BigDecimal("1"), 1, suite);
    guest = account("staff-guest@example.test", "CUSTOMER");
    reception = account("staff-reception@example.test", "RECEPTIONIST");
    admin = account("staff-admin@example.test", "ADMIN");
  }

  private long type(String name) {
    return insert(
        "insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,2,?,true)",
        hotel, name, new BigDecimal("800000"));
  }

  private long book(long type, LocalDate in, LocalDate out) throws Exception {
    var result =
        json(
                post("/api/v1/bookings").header("Idempotency-Key", "key-" + UUID.randomUUID()),
                guest,
                "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out
                    + "\",\"guests\":1,\"rooms\":1}")
            .andExpect(status().isCreated())
            .andReturn();
    return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.booking.id")).longValue();
  }

  private ResultActions act(long id, String action, MockHttpSession who) throws Exception {
    return json(post("/api/v1/bookings/{id}/" + action, id), who, "{}");
  }

  private String state(long id) {
    return db.queryForObject("select status from bookings where id=?", String.class, id);
  }

  @Test
  void receptionConfirmsChecksInAndOutAndFreesTheRestOfTheStay() throws Exception {
    long id = book(deluxe, today, today.plusDays(3));
    String code = db.queryForObject("select booking_code from bookings where id=?", String.class, id);

    mvc.perform(get("/api/v1/bookings").param("status", "PENDING").param("hotelId", String.valueOf(hotel)).session(reception))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.items[?(@.id==" + id + ")].customerEmail").value(contains("staff-guest@example.test")));
    mvc.perform(get("/api/v1/bookings").param("q", code.toLowerCase()).session(admin))
        .andExpect(jsonPath("$.data.totalItems").value(1));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(reception))
        .andExpect(jsonPath("$.data.actions").value(org.hamcrest.Matchers.contains("CONFIRM", "CANCEL", "MOVE_ROOM", "CHANGE_DATES")));

    // Not confirmed yet: no check-in.
    act(id, "check-in", reception).andExpect(status().isConflict());
    act(id, "confirm", reception)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.status").value("CONFIRMED"))
        .andExpect(jsonPath("$.data.actions").value(org.hamcrest.Matchers.contains("CHECK_IN", "CANCEL", "MOVE_ROOM", "CHANGE_DATES")));
    assertThat(db.queryForObject(
            "select count(*) from room_inventory i join booking_rooms br on br.id=i.booking_room_id"
                + " where br.booking_id=? and i.state='BOOKED'", Long.class, id))
        .isEqualTo(3);
    act(id, "confirm", reception).andExpect(status().isConflict());

    act(id, "check-in", reception)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.status").value("CHECKED_IN"))
        .andExpect(jsonPath("$.data.checkedInAt").isNotEmpty());
    // A checked-in guest cannot cancel online any more.
    json(post("/api/v1/bookings/{id}/cancel", id), guest, "{}").andExpect(status().isConflict());

    act(id, "check-out", reception)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.status").value("COMPLETED"));
    assertThat(state(id)).isEqualTo("COMPLETED");
    // Left on the first day: tonight and the next nights are free again.
    book(deluxe, today, today.plusDays(1));
    act(id, "check-out", reception).andExpect(status().isConflict());
  }

  @Test
  void checkInOnlyOnTheStayDates() throws Exception {
    long id = book(suite, today.plusDays(20), today.plusDays(21));
    act(id, "confirm", admin).andExpect(status().isOk());
    act(id, "check-in", reception)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Chưa tới ngày")));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(reception))
        .andExpect(jsonPath("$.data.actions").value(org.hamcrest.Matchers.contains("CANCEL", "MOVE_ROOM", "CHANGE_DATES")));
  }

  @Test
  void staffCancelNeedsAReasonAndFreesTheRoom() throws Exception {
    long id = book(suite, today.plusDays(30), today.plusDays(32));
    json(post("/api/v1/bookings/{id}/cancel", id), reception, "{}").andExpect(status().isBadRequest());
    json(post("/api/v1/bookings/{id}/cancel", id), reception, "{\"reason\":\"Khách gọi điện hủy\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.status").value("CANCELLED"))
        .andExpect(jsonPath("$.data.cancellationReason").value("Khách gọi điện hủy"));
    assertThat(db.queryForObject(
            "select count(*) from audit_events where action='BOOKING_CANCELLED_BY_STAFF' and target_id=?",
            Long.class, id))
        .isEqualTo(1);
    book(suite, today.plusDays(30), today.plusDays(32));
  }

  @Test
  void customersCannotUseTheDesk() throws Exception {
    long id = book(suite, today.plusDays(40), today.plusDays(41));
    mvc.perform(get("/api/v1/bookings").session(guest)).andExpect(status().isForbidden());
    act(id, "confirm", guest).andExpect(status().isForbidden());
    act(id, "check-in", guest).andExpect(status().isForbidden());
    act(id, "check-out", guest).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/bookings").param("status", "UNKNOWN").session(reception))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/bookings")).andExpect(status().isUnauthorized());
    assertThat(state(id)).isEqualTo("PENDING");
  }
}
