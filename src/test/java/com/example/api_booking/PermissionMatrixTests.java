package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * Who may call each endpoint. The table lists every /api/v1 endpoint: a new one that is not added
 * here fails {@link #everyEndpointIsListed}, so nobody forgets to decide its permission. Each row
 * is called by a visitor and by every role with a record that does not exist.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_permissions;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PermissionMatrixTests {
  private static final Set<String> EVERYONE = Set.of("VISITOR", "CUSTOMER", "RECEPTIONIST", "ADMIN");
  private static final Set<String> SIGNED_IN = Set.of("CUSTOMER", "RECEPTIONIST", "ADMIN");
  private static final Set<String> STAFF = Set.of("RECEPTIONIST", "ADMIN");
  private static final Set<String> CUSTOMER = Set.of("CUSTOMER");
  private static final Set<String> ADMIN = Set.of("ADMIN");

  private static final Map<String, Set<String>> MATRIX = new HashMap<>();

  private static void allow(Set<String> roles, String... endpoints) {
    for (String e : endpoints) MATRIX.put(e, roles);
  }

  static {
    allow(
        EVERYONE,
        "GET /api/v1/auth/csrf",
        "POST /api/v1/auth/login",
        "POST /api/v1/auth/register",
        "POST /api/v1/auth/forgot-password",
        "POST /api/v1/auth/verify-reset-code",
        "POST /api/v1/auth/reset-password",
        "GET /api/v1/hotels",
        "GET /api/v1/hotels/{id}",
        "GET /api/v1/hotels/{id}/room-types",
        "GET /api/v1/room-types/{id}",
        "GET /api/v1/destinations",
        "GET /api/v1/rooms",
        "GET /api/v1/rooms/{id}",
        "GET /api/v1/services",
        "GET /api/v1/suggestions",
        "GET /api/v1/payments/vnpay/ipn",
        "GET /api/v1/payments/vnpay/return");
    // Own records only: the services check the owner or the hotel.
    allow(
        SIGNED_IN,
        "GET /api/v1/auth/me",
        "GET /api/v1/users/me",
        "PATCH /api/v1/users/me",
        "PUT /api/v1/users/me/password",
        "GET /api/v1/bookings/{id}",
        "POST /api/v1/bookings/{id}/cancel",
        "GET /api/v1/bookings/{id}/change-quote",
        "POST /api/v1/bookings/{id}/change-dates",
        "GET /api/v1/payments/{id}");
    allow(
        CUSTOMER,
        "POST /api/v1/bookings",
        "GET /api/v1/bookings/me",
        "POST /api/v1/bookings/{id}/payments",
        "GET /api/v1/notifications/me",
        "GET /api/v1/notifications/me/unread-count",
        "POST /api/v1/notifications/me/read-all",
        "POST /api/v1/notifications/{id}/read");
    allow(
        STAFF,
        "GET /api/v1/bookings",
        "POST /api/v1/bookings/{id}/confirm",
        "POST /api/v1/bookings/{id}/check-in",
        "POST /api/v1/bookings/{id}/check-out",
        "GET /api/v1/bookings/{id}/rooms/{roomId}/options",
        "POST /api/v1/bookings/{id}/rooms/{roomId}/move",
        "GET /api/v1/staff/hotels",
        "GET /api/v1/housekeeping/rooms",
        "PUT /api/v1/housekeeping/rooms/{id}",
        "GET /api/v1/payments",
        "GET /api/v1/refunds");
    allow(
        ADMIN,
        "POST /api/v1/payments/{id}/confirm",
        "POST /api/v1/payments/{id}/refund",
        "POST /api/v1/refunds/{id}/complete");
  }

  /** Checked elsewhere: logout ends the shared session, the webhook has its own key. */
  private static final Set<String> TESTED_ELSEWHERE =
      Set.of("POST /api/v1/auth/logout", "POST /api/v1/payments/bank-transfers/webhook");

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  @Autowired
  @Qualifier("requestMappingHandlerMapping")
  RequestMappingHandlerMapping mappings;

  private final Map<String, MockHttpSession> sessions = new HashMap<>();

  @BeforeAll
  void accounts() throws Exception {
    for (String role : SIGNED_IN) sessions.put(role, account(role));
  }

  private MockHttpSession account(String role) throws Exception {
    String email = "matrix-" + role.toLowerCase() + "@example.test";
    mvc.perform(
        post("/api/v1/auth/register")
            .with(csrf())
            .contentType("application/json")
            .content(
                "{\"fullName\":\"Ma trận\",\"email\":\"" + email
                    + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}"));
    long id = db.queryForObject("select id from app_users where email=?", Long.class, email);
    db.update("update app_users set role=? where id=?", role, id);
    db.update("delete from user_roles where user_id=?", id);
    db.update("insert into user_roles(user_id,role_id) select ?,id from roles where name=?", id, role);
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

  private Stream<String> endpoints() {
    return mappings.getHandlerMethods().keySet().stream()
        .flatMap(
            m ->
                m.getMethodsCondition().getMethods().stream()
                    .flatMap(method -> m.getPatternValues().stream().map(path -> method + " " + path)))
        .filter(e -> e.contains(" /api/v1/"))
        // Declared only by a test class.
        .filter(e -> !e.endsWith("/admin/probe"))
        .filter(e -> !TESTED_ELSEWHERE.contains(e))
        .sorted();
  }

  /** Everything under /admin is ADMIN only, without listing each one. */
  private static Set<String> allowed(String endpoint) {
    return endpoint.contains(" /api/v1/admin/") ? ADMIN : MATRIX.get(endpoint);
  }

  @Test
  void everyEndpointIsListed() {
    var existing = endpoints().toList();
    assertThat(existing).hasSizeGreaterThan(70);
    assertThat(existing.stream().filter(e -> allowed(e) == null)).as("thiếu trong bảng quyền").isEmpty();
    assertThat(new TreeSet<>(MATRIX.keySet())).as("không còn tồn tại").isSubsetOf(existing);
  }

  private int call(String endpoint, String role) throws Exception {
    String[] parts = endpoint.split(" ");
    var call =
        request(HttpMethod.valueOf(parts[0]), parts[1].replaceAll("\\{\\w+}", "999999"))
            .with(csrf())
            .contentType("application/json")
            .content("{}");
    if (sessions.containsKey(role)) call.session(sessions.get(role));
    return mvc.perform(call).andReturn().getResponse().getStatus();
  }

  @ParameterizedTest
  @MethodSource("endpoints")
  void onlyAllowedRolesGetPast(String endpoint) throws Exception {
    var allowed = allowed(endpoint);
    if (allowed == null) return; // reported by everyEndpointIsListed
    for (String role : List.of("VISITOR", "CUSTOMER", "RECEPTIONIST", "ADMIN")) {
      int status = call(endpoint, role);
      String who = endpoint + " as " + role;
      if (allowed.contains(role)) assertThat(status).as(who).isNotIn(401, 403).isLessThan(500);
      else assertThat(status).as(who).isEqualTo(role.equals("VISITOR") ? 401 : 403);
    }
  }
}
