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
 * Administration: hotels, room types, physical rooms, accounts and partners. Only ADMIN; updates
 * need the version last seen; bookings keep working while the catalog changes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_admin;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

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
    guest = account("admin-guest@example.test", "CUSTOMER");
    reception = account("admin-reception@example.test", "RECEPTIONIST");
    admin = account("admin-main@example.test", "ADMIN");
  }

  private ResultActions put(String url, MockHttpSession who, String version, String body, Object... vars)
      throws Exception {
    var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url, vars);
    if (version != null) request.header("If-Match", "\"" + version + "\"");
    return json(request, who, body);
  }

  private long id(ResultActions result) throws Exception {
    return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.data.id")).longValue();
  }

  private static String hotelBody(String name, String timezone) {
    return "{\"name\":\"" + name + "\",\"address\":\"1 Đường Biển\",\"city\":\"Nha Trang\","
        + "\"contactEmail\":\"ks@example.test\",\"phone\":\"0258123456\",\"timezone\":\"" + timezone
        + "\",\"checkInTime\":\"14:00\",\"checkOutTime\":\"12:00\",\"cancellationPolicy\":\"FULL_REFUND_24H_V1\"}";
  }

  private static String typeBody(long hotel, String name, String price, boolean active) {
    return "{\"hotelId\":" + hotel + ",\"name\":\"" + name + "\",\"description\":\"Hướng biển\","
        + "\"capacity\":2,\"basePrice\":" + price + ",\"active\":" + active + "}";
  }

  private static String roomBody(String code, long type) {
    return "{\"code\":\"" + code + "\",\"name\":\"Phòng " + code + "\",\"roomTypeId\":" + type + ",\"floorNumber\":3}";
  }

  @Test
  void adminBuildsTheCatalogAndCustomersCanBookIt() throws Exception {
    json(post("/api/v1/admin/hotels"), admin, hotelBody("Biển Xanh", "Mars/Olympus")).andExpect(status().isBadRequest());
    long hotel =
        id(json(post("/api/v1/admin/hotels"), admin, hotelBody("Biển Xanh", "Asia/Ho_Chi_Minh"))
            .andExpect(status().isCreated())
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.data.city").value("Nha Trang")));
    // Update needs the version last seen.
    put("/api/v1/admin/hotels/{id}", admin, null, hotelBody("Biển Xanh 2", "Asia/Ho_Chi_Minh"), hotel)
        .andExpect(status().isBadRequest());
    put("/api/v1/admin/hotels/{id}", admin, "0", hotelBody("Biển Xanh 2", "Asia/Ho_Chi_Minh"), hotel)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.version").value(1));
    put("/api/v1/admin/hotels/{id}", admin, "0", hotelBody("Biển Xanh 3", "Asia/Ho_Chi_Minh"), hotel)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.data.code").value("VERSION_CONFLICT"));

    long type =
        id(json(post("/api/v1/admin/room-types"), admin, typeBody(hotel, "Hướng biển", "900000", true))
            .andExpect(status().isCreated()));
    long room = id(json(post("/api/v1/admin/rooms"), admin, roomBody("BX-301", type)).andExpect(status().isCreated()));
    json(post("/api/v1/admin/rooms"), admin, roomBody("BX-301", type)).andExpect(status().isConflict());
    mvc.perform(get("/api/v1/admin/rooms").param("hotelId", String.valueOf(hotel)).session(admin))
        .andExpect(jsonPath("$.data.totalItems").value(1))
        .andExpect(jsonPath("$.data.items[0].roomTypeName").value("Hướng biển"))
        .andExpect(jsonPath("$.data.items[0].hotelName").value("Biển Xanh 2"));

    // Sold right away in the public catalog and bookable.
    LocalDate in = today.plusDays(5);
    mvc.perform(get("/api/v1/room-types/{id}", type).param("checkIn", in.toString()).param("checkOut", in.plusDays(1).toString()))
        .andExpect(jsonPath("$.data.availableRooms").value(1));
    var booked =
        json(post("/api/v1/bookings").header("Idempotency-Key", "admin-key-" + UUID.randomUUID()), guest,
                "{\"roomTypeId\":" + type + ",\"checkIn\":\"" + in + "\",\"checkOut\":\"" + in.plusDays(1) + "\",\"guests\":1,\"rooms\":1}")
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.booking.totalPrice").value(900000.0));
    long booking = ((Number) JsonPath.read(booked.andReturn().getResponse().getContentAsString(), "$.data.booking.id")).longValue();

    // New price for new bookings only; the hotel of a type never changes.
    put("/api/v1/admin/room-types/{id}", admin, "0", typeBody(hotel, "Hướng biển", "1100000", true), type)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.basePrice").value(1100000));
    put("/api/v1/admin/room-types/{id}", admin, "1", typeBody(hotel + 999, "Hướng biển", "1100000", true), type)
        .andExpect(status().isBadRequest());
    assertThat(db.queryForObject("select total_price from bookings where id=?", BigDecimal.class, booking))
        .isEqualByComparingTo("900000");

    // A booked room cannot move to another type; it can stop being sold.
    long other = id(json(post("/api/v1/admin/room-types"), admin, typeBody(hotel, "Gia đình", "1500000", true)));
    put("/api/v1/admin/rooms/{id}", admin, "0", roomBody("BX-301", other), room)
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("1 đơn")));
    json(post("/api/v1/admin/rooms/{id}/lock", room), admin, "{}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.locked").value(true))
        .andExpect(jsonPath("$.data.upcomingBookings").value(1));
    json(post("/api/v1/admin/rooms/{id}/lock", room), admin, "{}").andExpect(status().isConflict());
    mvc.perform(get("/api/v1/room-types/{id}", type).param("checkIn", in.plusDays(3).toString()).param("checkOut", in.plusDays(4).toString()))
        .andExpect(jsonPath("$.data.availableRooms").value(0));
    json(post("/api/v1/admin/rooms/{id}/unlock", room), admin, "{}").andExpect(jsonPath("$.data.locked").value(false));
    assertThat(db.queryForObject("select status from bookings where id=?", String.class, booking)).isEqualTo("PENDING");

    // A type that stops selling disappears from the public catalog.
    put("/api/v1/admin/room-types/{id}", admin, "1", typeBody(hotel, "Hướng biển", "1100000", false), type)
        .andExpect(jsonPath("$.data.active").value(false));
    mvc.perform(get("/api/v1/room-types/{id}", type)).andExpect(status().isNotFound());
    json(post("/api/v1/admin/rooms"), admin, roomBody("BX-302", type)).andExpect(status().isBadRequest());
    assertThat(db.queryForObject("select count(*) from audit_events where action like 'ROOM%' or action like 'HOTEL%'", Long.class))
        .isGreaterThanOrEqualTo(8);
  }

  @Test
  void accountsRolesAndLocks() throws Exception {
    long reception = db.queryForObject("select id from app_users where email='admin-reception@example.test'", Long.class);
    long self = db.queryForObject("select id from app_users where email='admin-main@example.test'", Long.class);
    mvc.perform(get("/api/v1/admin/users").param("q", "admin-").param("role", "RECEPTIONIST").session(admin))
        .andExpect(jsonPath("$.data.totalItems").value(1))
        .andExpect(jsonPath("$.data.items[0].email").value("admin-reception@example.test"))
        .andExpect(jsonPath("$.data.items[0].passwordHash").doesNotExist());
    put("/api/v1/admin/users/{id}/role", admin, null, "{\"role\":\"OWNER\"}", reception).andExpect(status().isBadRequest());
    put("/api/v1/admin/users/{id}/role", admin, null, "{\"role\":\"CUSTOMER\"}", self).andExpect(status().isConflict());
    json(post("/api/v1/admin/users/{id}/lock", self), admin, "{}").andExpect(status().isConflict());

    // Locking ends the receptionist's session.
    json(post("/api/v1/admin/users/{id}/lock", reception), admin, "{}")
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.enabled").value(false));
    mvc.perform(get("/api/v1/bookings").session(this.reception)).andExpect(status().isUnauthorized());
    json(post("/api/v1/admin/users/{id}/unlock", reception), admin, "{}").andExpect(jsonPath("$.data.enabled").value(true));

    // Promote to admin and back; the other admin keeps the system administrable.
    put("/api/v1/admin/users/{id}/role", admin, null, "{\"role\":\"ADMIN\"}", reception)
        .andExpect(jsonPath("$.data.role").value("ADMIN"));
    assertThat(db.queryForList("select r.name from user_roles ur join roles r on r.id=ur.role_id where ur.user_id=?", String.class, reception))
        .containsExactly("ADMIN");
    put("/api/v1/admin/users/{id}/role", admin, null, "{\"role\":\"RECEPTIONIST\"}", reception)
        .andExpect(jsonPath("$.data.role").value("RECEPTIONIST"));
  }

  @Test
  void partnersAndTheirRooms() throws Exception {
    String body = "{\"name\":\"Công ty Sóng\",\"contact\":\"0905000111\",\"taxCode\":\"0312345678\",\"address\":\"Đà Nẵng\"}";
    long partner = id(json(post("/api/v1/admin/partners"), admin, body).andExpect(status().isCreated()));
    json(post("/api/v1/admin/partners"), admin, body).andExpect(status().isConflict());
    put("/api/v1/admin/partners/{id}", admin, "0", body.replace("Sóng", "Sóng Mới"), partner)
        .andExpect(jsonPath("$.data.name").value("Công ty Sóng Mới"));
    put("/api/v1/admin/partners/{id}", admin, "0", body, partner).andExpect(status().isConflict());

    long hotel = id(json(post("/api/v1/admin/hotels"), admin, hotelBody("Đối Tác", "Asia/Ho_Chi_Minh")));
    long type = id(json(post("/api/v1/admin/room-types"), admin, typeBody(hotel, "Đôi", "500000", true)));
    long room = id(json(post("/api/v1/admin/rooms"), admin, roomBody("DT-101", type)));
    put("/api/v1/admin/partners/{id}/rooms/{room}", admin, null, "{}", partner, room).andExpect(status().isOk());
    put("/api/v1/admin/partners/{id}/rooms/{room}", admin, null, "{}", partner, room).andExpect(status().isConflict());
    mvc.perform(get("/api/v1/admin/partners/{id}/rooms", partner).session(admin))
        .andExpect(jsonPath("$.data.items[0].code").value("DT-101"));
    json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/admin/partners/{id}/rooms/{room}", partner, room), admin, "")
        .andExpect(status().isOk());
    json(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/v1/admin/partners/{id}/rooms/{room}", partner, room), admin, "")
        .andExpect(status().isNotFound());
    mvc.perform(get("/api/v1/admin/partners").param("q", "sóng").session(admin))
        .andExpect(jsonPath("$.data.totalItems").value(1));
  }

  @Test
  void onlyAdmins() throws Exception {
    for (var who : new MockHttpSession[] {guest, reception}) {
      mvc.perform(get("/api/v1/admin/hotels").session(who)).andExpect(status().isForbidden());
      mvc.perform(get("/api/v1/admin/users").session(who)).andExpect(status().isForbidden());
      json(post("/api/v1/admin/rooms"), who, roomBody("X-1", 1)).andExpect(status().isForbidden());
    }
    mvc.perform(get("/api/v1/admin/partners")).andExpect(status().isUnauthorized());
  }
}
