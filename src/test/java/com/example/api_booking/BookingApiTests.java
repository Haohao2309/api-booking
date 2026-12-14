package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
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
 * Customer booking: create (idempotent, server-priced, rooms picked by the server), my bookings,
 * owner-only detail and cancel. Own in-memory database: one hotel, Deluxe (2 rooms, 2 guests,
 * 1.000.000/night), Suite (1 room), a breakfast service and a service of another hotel.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_customer;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  long deluxe;
  long suite;
  long breakfast;
  long otherService;
  final LocalDate start = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(20);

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

  private long hotel(String name) {
    return insert(
        "insert into hotels(name,address,city,contact_email,phone,timezone,check_in_time,check_out_time)"
            + " values(?,?,?,?,?,?,?,?)",
        name, "1 Đường Thử", "Hà Nội", "lienhe@example.test", "0241234567", "Asia/Ho_Chi_Minh",
        java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
  }

  private long type(long hotel, String name, int capacity, String price) {
    return insert(
        "insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,?,?,true)",
        hotel, name, capacity, new BigDecimal(price));
  }

  private void room(String code, long typeId) {
    insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,false,?)",
        code, "Phòng " + code, "LEGACY", new BigDecimal("1"), 1, typeId);
  }

  @BeforeAll
  void seed() {
    long hotel = hotel("Khách sạn Đặt Thử");
    long other = hotel("Khách sạn Khác");
    deluxe = type(hotel, "Deluxe", 2, "1000000");
    suite = type(hotel, "Suite", 4, "3000000");
    room("BK-101", deluxe);
    room("BK-102", deluxe);
    room("BK-301", suite);
    breakfast =
        insert(
            "insert into hotel_services(hotel_id,name,unit_price,unit,active) values(?,?,?,?,true)",
            hotel, "Bữa sáng", new BigDecimal("150000"), "suất");
    otherService =
        insert(
            "insert into hotel_services(hotel_id,name,unit_price,unit,active) values(?,?,?,?,true)",
            other, "Đưa đón", new BigDecimal("300000"), "chuyến");
  }

  private ResultActions json(MockHttpServletRequestBuilder request, MockHttpSession session, String body)
      throws Exception {
    if (session != null) request.session(session);
    return mvc.perform(request.with(csrf()).contentType("application/json").content(body));
  }

  private MockHttpSession customer(String email) throws Exception {
    json(
            post("/api/v1/auth/register"),
            null,
            "{\"fullName\":\"Khách " + email + "\",\"email\":\"" + email
                + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}")
        .andExpect(status().isCreated());
    return (MockHttpSession)
        json(post("/api/v1/auth/login"), null, "{\"email\":\"" + email + "\",\"password\":\"password-1\"}")
            .andExpect(status().isOk())
            .andReturn()
            .getRequest()
            .getSession(false);
  }

  private String body(long type, LocalDate in, LocalDate out, int guests, int rooms, String services) {
    return "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out
        + "\",\"guests\":" + guests + ",\"rooms\":" + rooms + ",\"services\":" + services + "}";
  }

  private ResultActions book(MockHttpSession s, String key, String body) throws Exception {
    var request = post("/api/v1/bookings");
    if (key != null) request.header("Idempotency-Key", key);
    return json(request, s, body);
  }

  private long id(ResultActions result) throws Exception {
    return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.data.booking.id"))
        .longValue();
  }

  @Test
  void createsAPricedPendingBookingOnceForTheSameKey() throws Exception {
    var s = customer("book-a@example.test");
    String key = "key-" + UUID.randomUUID();
    String body =
        body(deluxe, start, start.plusDays(2), 2, 1,
            "[{\"serviceId\":" + breakfast + ",\"quantity\":2}]");
    var created =
        book(s, key, body)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.booking.status").value("PENDING"))
            .andExpect(jsonPath("$.data.booking.code").value(org.hamcrest.Matchers.startsWith("WBO")))
            .andExpect(jsonPath("$.data.booking.nights").value(2))
            .andExpect(jsonPath("$.data.booking.hotelName").value("Khách sạn Đặt Thử"))
            .andExpect(jsonPath("$.data.roomsTotal").value(2000000.0))
            .andExpect(jsonPath("$.data.servicesTotal").value(300000.0))
            .andExpect(jsonPath("$.data.booking.totalPrice").value(2300000.0))
            .andExpect(jsonPath("$.data.rooms", hasSize(1)))
            .andExpect(jsonPath("$.data.actions").value(org.hamcrest.Matchers.contains("PAY", "CANCEL", "CHANGE_DATES")))
            .andExpect(jsonPath("$.data.payment.holdExpiresAt").isNotEmpty());
    long id = id(created);
    assertThat(db.queryForObject(
            "select count(*) from room_inventory i join booking_rooms br on br.id=i.booking_room_id"
                + " where br.booking_id=? and i.state='HELD'", Long.class, id))
        .isEqualTo(2);

    // Same key again (double click, retry): same booking, nothing new.
    book(s, key, body).andExpect(status().isOk()).andExpect(jsonPath("$.data.booking.id").value(id));
    assertThat(db.queryForObject("select count(*) from bookings where id>=?", Long.class, id)).isEqualTo(1);
  }

  @Test
  void refusesWhenTheTypeIsSoldOutAndFreesRoomsOnCancel() throws Exception {
    var s = customer("book-b@example.test");
    LocalDate in = start.plusDays(5);
    long first =
        id(book(s, "key-" + UUID.randomUUID(), body(suite, in, in.plusDays(1), 2, 1, "[]"))
            .andExpect(status().isCreated()));
    // Overlapping night: the only Suite is held.
    book(s, "key-" + UUID.randomUUID(), body(suite, in, in.plusDays(3), 2, 1, "[]"))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.data.code").value("ROOM_NOT_AVAILABLE"));
    // Back-to-back stay [out, …) is fine.
    book(s, "key-" + UUID.randomUUID(), body(suite, in.plusDays(1), in.plusDays(2), 2, 1, "[]"))
        .andExpect(status().isCreated());
    // The catalog stops counting it too.
    mvc.perform(get("/api/v1/hotels/{id}/room-types", db.queryForObject("select hotel_id from room_types where id=?", Long.class, suite))
            .param("checkIn", in.toString()).param("checkOut", in.plusDays(1).toString()))
        .andExpect(jsonPath("$.data.items[?(@.name=='Suite')]").isEmpty());

    json(post("/api/v1/bookings/{id}/cancel", first), s, "{\"reason\":\"Đổi lịch\"}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.status").value("CANCELLED"))
        .andExpect(jsonPath("$.data.cancellationReason").value("Đổi lịch"))
        .andExpect(jsonPath("$.data.actions", hasSize(0)));
    json(post("/api/v1/bookings/{id}/cancel", first), s, "{}").andExpect(status().isConflict());
    book(s, "key-" + UUID.randomUUID(), body(suite, in, in.plusDays(1), 2, 1, "[]"))
        .andExpect(status().isCreated());
  }

  @Test
  void validatesTheRequestOnTheServer() throws Exception {
    var s = customer("book-c@example.test");
    book(s, null, body(deluxe, start, start.plusDays(1), 1, 1, "[]")).andExpect(status().isBadRequest());
    book(s, "short", body(deluxe, start, start.plusDays(1), 1, 1, "[]")).andExpect(status().isBadRequest());
    LocalDate past = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).minusDays(1);
    book(s, "key-" + UUID.randomUUID(), body(deluxe, past, past.plusDays(1), 1, 1, "[]"))
        .andExpect(status().isBadRequest());
    book(s, "key-" + UUID.randomUUID(), body(deluxe, start, start.plusDays(31), 1, 1, "[]"))
        .andExpect(status().isBadRequest());
    book(s, "key-" + UUID.randomUUID(), body(deluxe, start, start.plusDays(1), 3, 1, "[]"))
        .andExpect(status().isBadRequest());
    book(s, "key-" + UUID.randomUUID(), body(deluxe, start, start.plusDays(1), 1, 2, "[]"))
        .andExpect(status().isBadRequest());
    book(s, "key-" + UUID.randomUUID(),
            body(deluxe, start, start.plusDays(1), 1, 1, "[{\"serviceId\":" + otherService + ",\"quantity\":1}]"))
        .andExpect(status().isBadRequest());
    book(s, "key-" + UUID.randomUUID(), body(999999, start, start.plusDays(1), 1, 1, "[]"))
        .andExpect(status().isNotFound());
    // Prices from the client are ignored: the record has no such field.
    book(s, "key-" + UUID.randomUUID(),
            body(deluxe, start.plusDays(9), start.plusDays(10), 1, 1, "[]").replace("}", ",\"totalPrice\":1}"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.booking.totalPrice").value(1000000.0));
  }

  @Test
  void customersOnlySeeTheirOwnBookings() throws Exception {
    var owner = customer("book-d@example.test");
    var other = customer("book-e@example.test");
    LocalDate in = start.plusDays(12);
    long id =
        id(book(owner, "key-" + UUID.randomUUID(), body(deluxe, in, in.plusDays(1), 1, 1, "[]"))
            .andExpect(status().isCreated()));
    mvc.perform(get("/api/v1/bookings/me").session(owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.totalItems").value(1))
        .andExpect(jsonPath("$.data.items[0].id").value(id));
    mvc.perform(get("/api/v1/bookings/me").param("status", "CANCELLED").session(owner))
        .andExpect(jsonPath("$.data.totalItems").value(0));
    mvc.perform(get("/api/v1/bookings/me").param("status", "DONE").session(owner))
        .andExpect(status().isBadRequest());
    mvc.perform(get("/api/v1/bookings/me").session(other)).andExpect(jsonPath("$.data.totalItems").value(0));
    mvc.perform(get("/api/v1/bookings/{id}", id).session(other)).andExpect(status().isNotFound());
    json(post("/api/v1/bookings/{id}/cancel", id), other, "{}").andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/bookings/{id}", id).session(owner))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.booking.customerEmail").value("book-d@example.test"));
  }

  @Test
  void needsACustomerLogin() throws Exception {
    book(null, "key-" + UUID.randomUUID(), body(deluxe, start, start.plusDays(1), 1, 1, "[]"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get("/api/v1/bookings/me")).andExpect(status().isUnauthorized());
  }
}
