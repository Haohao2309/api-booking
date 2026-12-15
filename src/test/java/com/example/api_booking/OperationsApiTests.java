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
 * Hotel operations: receptionists see only their assigned hotels, housekeeping gates check-in,
 * the desk moves a guest to another room, and admins manage services, suggestions, amenities
 * and room photos.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_ops;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "app.cloudinary.api-secret="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperationsApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  long north;
  long south;
  long deluxe;
  long southType;
  long room1;
  long room2;
  long southRoom;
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
    north = hotel("Khách sạn Bắc");
    south = hotel("Khách sạn Nam");
    deluxe = insert("insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,2,?,true)", north, "Deluxe", new BigDecimal("700000"));
    southType = insert("insert into room_types(hotel_id,name,capacity,base_price,active) values(?,?,2,?,true)", south, "Đôi", new BigDecimal("500000"));
    room1 = room("OP-101", deluxe);
    room2 = room("OP-102", deluxe);
    southRoom = room("OP-201", southType);
    guest = account("ops-guest@example.test", "CUSTOMER");
    admin = account("ops-admin@example.test", "ADMIN");
    reception = account("ops-reception@example.test", "RECEPTIONIST");
    long desk = db.queryForObject("select id from app_users where email='ops-reception@example.test'", Long.class);
    json(put("/api/v1/admin/users/{id}/hotels", desk), admin, "{\"ids\":[" + north + "]}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data[0].id").value(north));
  }

  private static MockHttpServletRequestBuilder put(String url, Object... vars) {
    return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url, vars);
  }

  private long hotel(String name) {
    return insert(
        "insert into hotels(name,address,city,contact_email,phone,timezone,check_in_time,check_out_time)"
            + " values(?,?,?,?,?,?,?,?)",
        name, "1 Đường Thử", "Huế", "ops@example.test", "0234123456", "Asia/Ho_Chi_Minh",
        java.sql.Time.valueOf("00:00:00"), java.sql.Time.valueOf("12:00:00"));
  }

  private long room(String code, long type) {
    return insert(
        "insert into rooms(code,name,type,price,capacity,locked,room_type_id) values(?,?,?,?,?,false,?)",
        code, "Phòng " + code, "LEGACY", new BigDecimal("1"), 2, type);
  }

  private long book(long type, LocalDate in, LocalDate out) throws Exception {
    var result =
        json(
                post("/api/v1/bookings").header("Idempotency-Key", "ops-" + UUID.randomUUID()),
                guest,
                "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + out + "\",\"guests\":1,\"rooms\":1}")
            .andExpect(status().isCreated())
            .andReturn();
    return ((Number) JsonPath.read(result.getResponse().getContentAsString(), "$.data.booking.id")).longValue();
  }

  private ResultActions act(long id, String action) throws Exception {
    return json(post("/api/v1/bookings/{id}/" + action, id), reception, "{}");
  }

  private long bookedRoom(long booking) {
    return db.queryForObject("select room_id from booking_rooms where booking_id=?", Long.class, booking);
  }

  @Test
  void receptionistSeesOnlyAssignedHotels() throws Exception {
    long mine = book(deluxe, today.plusDays(60), today.plusDays(61));
    long other = book(southType, today.plusDays(60), today.plusDays(61));
    mvc.perform(get("/api/v1/staff/hotels").session(reception))
        .andExpect(jsonPath("$.data[*].id").value(contains((int) north)));
    mvc.perform(get("/api/v1/bookings").param("size", "100").session(reception))
        .andExpect(jsonPath("$.data.items[?(@.id==" + other + ")]").isEmpty())
        .andExpect(jsonPath("$.data.items[?(@.id==" + mine + ")]").isNotEmpty());
    mvc.perform(get("/api/v1/bookings/{id}", other).session(reception)).andExpect(status().isNotFound());
    act(other, "confirm").andExpect(status().isNotFound());
    act(mine, "confirm").andExpect(status().isOk());
    // ADMIN sees every hotel; only receptionists get hotels assigned.
    mvc.perform(get("/api/v1/bookings/{id}", other).session(admin)).andExpect(status().isOk());
    long adminId = db.queryForObject("select id from app_users where email='ops-admin@example.test'", Long.class);
    json(put("/api/v1/admin/users/{id}/hotels", adminId), admin, "{\"ids\":[" + north + "]}").andExpect(status().isConflict());
    long desk = db.queryForObject("select id from app_users where email='ops-reception@example.test'", Long.class);
    json(put("/api/v1/admin/users/{id}/hotels", desk), admin, "{\"ids\":[999999]}").andExpect(status().isBadRequest());
    json(put("/api/v1/admin/users/{id}/hotels", desk), reception, "{\"ids\":[]}").andExpect(status().isForbidden());
  }

  @Test
  void housekeepingGatesCheckInAndTheDeskMovesTheGuest() throws Exception {
    long id = book(deluxe, today, today.plusDays(2));
    long first = bookedRoom(id);
    long other = first == room1 ? room2 : room1;
    act(id, "confirm").andExpect(status().isOk());

    // The room is dirty: no check-in until housekeeping marks it clean or the guest moves.
    json(put("/api/v1/housekeeping/rooms/{id}", first), reception, "{\"status\":\"DIRTY\",\"note\":\"Khách trước vừa trả\"}")
        .andExpect(status().isOk());
    json(put("/api/v1/housekeeping/rooms/{id}", southRoom), reception, "{\"status\":\"CLEAN\"}").andExpect(status().isNotFound());
    act(id, "check-in").andExpect(status().isConflict()).andExpect(jsonPath("$.data.code").value("ROOM_NOT_READY"));
    mvc.perform(get("/api/v1/housekeeping/rooms").param("status", "DIRTY").session(reception))
        .andExpect(jsonPath("$.data.items[?(@.id==" + first + ")].arrivingBooking").isNotEmpty())
        .andExpect(jsonPath("$.data.items[?(@.id==" + southRoom + ")]").isEmpty());

    mvc.perform(get("/api/v1/bookings/{id}/rooms/{room}/options", id, first).session(reception))
        .andExpect(jsonPath("$.data[*].id").value(contains((int) other)));
    json(post("/api/v1/bookings/{id}/rooms/{room}/move", id, first), reception, "{\"toRoomId\":" + southRoom + "}")
        .andExpect(status().isBadRequest());
    json(post("/api/v1/bookings/{id}/rooms/{room}/move", id, first), reception, "{\"toRoomId\":" + other + "}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.rooms[0].roomId").value(other))
        .andExpect(jsonPath("$.data.booking.totalPrice").value(1400000.0));
    assertThat(db.queryForObject(
            "select count(*) from room_inventory where room_id=? and state='BOOKED' and stay_date<?",
            Long.class, other, today.plusDays(2))).isEqualTo(2);
    assertThat(db.queryForObject(
            "select count(*) from room_inventory where room_id=? and state<>'AVAILABLE' and stay_date<?",
            Long.class, first, today.plusDays(2))).isZero();
    act(id, "check-in").andExpect(status().isOk());

    // Check-out leaves the room dirty for housekeeping.
    act(id, "check-out").andExpect(status().isOk());
    assertThat(db.queryForObject("select housekeeping_status from rooms where id=?", String.class, other)).isEqualTo("DIRTY");
    json(put("/api/v1/housekeeping/rooms/{id}", other), reception, "{\"status\":\"CLEAN\"}").andExpect(status().isOk());
    json(put("/api/v1/housekeeping/rooms/{id}", first), reception, "{\"status\":\"CLEAN\"}").andExpect(status().isOk());
  }

  @Test
  void adminManagesServicesSuggestionsAmenitiesAndPhotos() throws Exception {
    String service = "{\"hotelId\":" + north + ",\"name\":\"Bữa sáng\",\"unitPrice\":120000,\"unit\":\"người\",\"active\":true}";
    long sid = ((Number) JsonPath.read(json(post("/api/v1/admin/services"), admin, service).andExpect(status().isCreated())
        .andReturn().getResponse().getContentAsString(), "$.data.id")).longValue();
    mvc.perform(get("/api/v1/services").param("hotelId", String.valueOf(north)))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Bữa sáng")));
    json(put("/api/v1/admin/services/{id}", sid), admin, service.replace("true", "false")).andExpect(status().isOk());
    mvc.perform(get("/api/v1/services").param("hotelId", String.valueOf(north))).andExpect(jsonPath("$.data.totalItems").value(0));
    json(put("/api/v1/admin/services/{id}", sid), admin, service.replace("\"hotelId\":" + north, "\"hotelId\":" + south))
        .andExpect(status().isBadRequest());

    json(post("/api/v1/admin/suggestions"), admin,
            "{\"hotelId\":" + north + ",\"name\":\"Chợ đêm\",\"category\":\"Mua sắm\",\"latitude\":16.4,\"active\":true}")
        .andExpect(status().isBadRequest());
    json(post("/api/v1/admin/suggestions"), admin,
            "{\"hotelId\":" + north + ",\"name\":\"Chợ đêm\",\"category\":\"Mua sắm\",\"active\":true}")
        .andExpect(status().isCreated());
    mvc.perform(get("/api/v1/suggestions").param("hotelId", String.valueOf(north)))
        .andExpect(jsonPath("$.data.items[*].name").value(contains("Chợ đêm")));

    long amenity = ((Number) JsonPath.read(json(post("/api/v1/admin/amenities"), admin, "{\"name\":\"Bồn tắm nước nóng\",\"active\":true}")
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.data.id")).longValue();
    json(put("/api/v1/admin/room-types/{id}/amenities", deluxe), admin, "{\"ids\":[" + amenity + "]}")
        .andExpect(jsonPath("$.data").value(contains((int) amenity)));
    mvc.perform(get("/api/v1/room-types/{id}", deluxe))
        .andExpect(jsonPath("$.data.amenities[*].name").value(contains("Bồn tắm nước nóng")));

    json(put("/api/v1/admin/rooms/{id}/images", room1), admin, "{\"urls\":[\"http://insecure.test/a.jpg\"]}").andExpect(status().isBadRequest());
    json(put("/api/v1/admin/rooms/{id}/images", room1), admin, "{\"urls\":[\"https://img.test/a.jpg\",\"https://img.test/b.jpg\"]}")
        .andExpect(jsonPath("$.data").value(contains("https://img.test/a.jpg", "https://img.test/b.jpg")));
    mvc.perform(get("/api/v1/hotels/{id}", north)).andExpect(jsonPath("$.data.coverImage").value("https://img.test/a.jpg"));

    json(post("/api/v1/admin/services"), reception, service).andExpect(status().isForbidden());
    mvc.perform(get("/api/v1/housekeeping/rooms").session(guest)).andExpect(status().isForbidden());
  }

  @Test
  void photoUploadIsOffWithoutCloudinary() throws Exception {
    json(post("/api/v1/admin/images/upload-ticket"), admin, "{\"purpose\":\"ROOM\"}")
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.data.code").value("IMAGE_UPLOAD_UNAVAILABLE"));
  }
}
