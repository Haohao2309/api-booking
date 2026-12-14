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
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
 * VNPAY payment: the signed payment URL, the IPN and return results (signature, amount, unknown
 * order, repeats), failed payments and the payment methods shown on the booking.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_vnpay;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class VnpayApiTests {
  static final String SECRET = "test-vnpay-secret";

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
            "Khách sạn VNPAY", "3 Đường Thử", "Đà Nẵng", "lienhe@example.test", "0236123456",
            "Asia/Ho_Chi_Minh", java.sql.Time.valueOf("14:00:00"), java.sql.Time.valueOf("12:00:00"));
    single = type("Đơn", "1450000");
    family = type("Gia đình", "1000000");
    room("VP-101", single);
    room("VP-201", family);
    room("VP-202", family);
    guest = account("vnp-guest@example.test", "CUSTOMER");
    other = account("vnp-other@example.test", "CUSTOMER");
    reception = account("vnp-reception@example.test", "RECEPTIONIST");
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
        "{\"option\":\"" + option + "\",\"method\":\"VNPAY\"}");
  }

  private static String enc(String s) {
    return URLEncoder.encode(s, StandardCharsets.US_ASCII);
  }

  /** HMAC-SHA512 over the sorted, encoded fields, written here independently of the app code. */
  static String hmac(Map<String, String> fields) throws Exception {
    var sb = new StringBuilder();
    for (var e : new TreeMap<>(fields).entrySet()) {
      if (e.getKey().equals("vnp_SecureHash")) continue;
      if (sb.length() > 0) sb.append('&');
      sb.append(enc(e.getKey())).append('=').append(enc(e.getValue()));
    }
    var mac = Mac.getInstance("HmacSHA512");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
    return HexFormat.of().formatHex(mac.doFinal(sb.toString().getBytes(StandardCharsets.UTF_8)));
  }

  private static Map<String, String> query(String url) {
    var out = new TreeMap<String, String>();
    for (var part : url.substring(url.indexOf('?') + 1).split("&")) {
      int i = part.indexOf('=');
      out.put(part.substring(0, i), URLDecoder.decode(part.substring(i + 1), StandardCharsets.US_ASCII));
    }
    return out;
  }

  /** A VNPAY result as VNPAY would send it, signed with the test secret. */
  private Map<String, String> result(String ref, String amount, String code, String txn) throws Exception {
    var f = new TreeMap<String, String>();
    f.put("vnp_Amount", amount);
    f.put("vnp_BankCode", "NCB");
    f.put("vnp_OrderInfo", "Thanh toan don thu");
    f.put("vnp_PayDate", "20261215103000");
    f.put("vnp_ResponseCode", code);
    f.put("vnp_TmnCode", "TESTTMN1");
    f.put("vnp_TransactionNo", txn);
    f.put("vnp_TransactionStatus", code);
    f.put("vnp_TxnRef", ref);
    f.put("vnp_SecureHash", hmac(f));
    return f;
  }

  private ResultActions call(String path, Map<String, String> fields) throws Exception {
    var req = get(path);
    fields.forEach((k, v) -> req.param(k, v));
    return mvc.perform(req);
  }

  private String state(long id) {
    return db.queryForObject("select status from bookings where id=?", String.class, id);
  }

  private String paymentState(String ref) {
    return db.queryForObject("select status from payments where merchant_reference=?", String.class, ref);
  }

  @Test
  void startReturnsSignedVnpayUrl() throws Exception {
    long b = book(guest, single, today.plusDays(10), today.plusDays(11));
    var r = pay(b, "FULL", "vnp-" + UUID.randomUUID(), guest).andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.method").value("VNPAY"))
        .andExpect(jsonPath("$.data.transfer").doesNotExist());
    String body = r.andReturn().getResponse().getContentAsString();
    String url = JsonPath.read(body, "$.data.payUrl");
    String ref = JsonPath.read(body, "$.data.reference");
    BigDecimal amount = new BigDecimal(JsonPath.read(body, "$.data.amount").toString());
    assertThat(url).startsWith("https://sandbox.vnpayment.vn/paymentv2/vpcpay.html?");
    var q = query(url);
    assertThat(q).containsEntry("vnp_TmnCode", "TESTTMN1").containsEntry("vnp_TxnRef", ref)
        .containsEntry("vnp_Version", "2.1.0").containsEntry("vnp_Command", "pay")
        .containsEntry("vnp_CurrCode", "VND")
        .containsEntry("vnp_ReturnUrl", "http://localhost:5173/payments/vnpay/return")
        .containsEntry("vnp_Amount", amount.movePointRight(2).setScale(0).toPlainString());
    assertThat(q.get("vnp_SecureHash")).isEqualTo(hmac(q));
    // The booking shows both configured methods, VNPAY first.
    json(get("/api/v1/bookings/{id}", b), guest, "")
        .andExpect(jsonPath("$.data.payment.paymentMethods[0]").value("VNPAY"))
        .andExpect(jsonPath("$.data.payment.paymentMethods[1]").value("VIETQR"));
    // Another customer cannot open a VNPAY request on this booking.
    pay(b, "FULL", "vnp-" + UUID.randomUUID(), other).andExpect(status().isNotFound());
  }

  @Test
  void ipnConfirmsBookingOnceAndReturnSeesIt() throws Exception {
    long b = book(guest, single, today.plusDays(12), today.plusDays(13));
    String body = pay(b, "FULL", "vnp-" + UUID.randomUUID(), guest).andReturn().getResponse().getContentAsString();
    String ref = JsonPath.read(body, "$.data.reference");
    String amount = query(JsonPath.read(body, "$.data.payUrl")).get("vnp_Amount");
    var ok = result(ref, amount, "00", "14512345");

    call("/api/v1/payments/vnpay/ipn", ok)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.RspCode").value("00"));
    assertThat(state(b)).isEqualTo("CONFIRMED");
    assertThat(paymentState(ref)).isEqualTo("PAID");
    // VNPAY retries the IPN: already confirmed.
    call("/api/v1/payments/vnpay/ipn", ok).andExpect(jsonPath("$.RspCode").value("02"));
    // The customer's return page arrives after the IPN: no second payment, booking id for the link.
    call("/api/v1/payments/vnpay/return", ok)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.data.result").value("ALREADY_PAID"))
        .andExpect(jsonPath("$.data.bookingId").value((int) b));
    assertThat(db.queryForObject(
        "select count(*) from payments where booking_id=? and status='PAID'", Integer.class, b)).isEqualTo(1);
  }

  @Test
  void returnAloneConfirmsWhenIpnCannotReachServer() throws Exception {
    long b = book(guest, family, today.plusDays(14), today.plusDays(16));
    String body = pay(b, "DEPOSIT", "vnp-" + UUID.randomUUID(), guest).andReturn().getResponse().getContentAsString();
    String ref = JsonPath.read(body, "$.data.reference");
    String amount = query(JsonPath.read(body, "$.data.payUrl")).get("vnp_Amount");
    call("/api/v1/payments/vnpay/return", result(ref, amount, "00", "14599999"))
        .andExpect(jsonPath("$.data.result").value("APPLIED"));
    assertThat(state(b)).isEqualTo("CONFIRMED");
  }

  @Test
  void rejectsForgedWrongAmountAndUnknownResults() throws Exception {
    long b = book(guest, family, today.plusDays(20), today.plusDays(21));
    String body = pay(b, "FULL", "vnp-" + UUID.randomUUID(), guest).andReturn().getResponse().getContentAsString();
    String ref = JsonPath.read(body, "$.data.reference");
    String amount = query(JsonPath.read(body, "$.data.payUrl")).get("vnp_Amount");

    var forged = new TreeMap<>(result(ref, amount, "00", "1"));
    forged.put("vnp_Amount", "100");
    call("/api/v1/payments/vnpay/ipn", forged).andExpect(jsonPath("$.RspCode").value("97"));
    call("/api/v1/payments/vnpay/return", forged).andExpect(status().isBadRequest());

    call("/api/v1/payments/vnpay/ipn", result(ref, "100", "00", "2"))
        .andExpect(jsonPath("$.RspCode").value("04"));
    call("/api/v1/payments/vnpay/ipn", result("WBOTTNOTHERE", amount, "00", "3"))
        .andExpect(jsonPath("$.RspCode").value("01"));
    assertThat(state(b)).isEqualTo("PENDING");
    assertThat(paymentState(ref)).isEqualTo("PENDING");
  }

  @Test
  void cancelledPaymentFailsAndCustomerCanTryAgain() throws Exception {
    long b = book(guest, single, today.plusDays(25), today.plusDays(26));
    String body = pay(b, "FULL", "vnp-" + UUID.randomUUID(), guest).andReturn().getResponse().getContentAsString();
    String ref = JsonPath.read(body, "$.data.reference");
    String amount = query(JsonPath.read(body, "$.data.payUrl")).get("vnp_Amount");
    // 24: the customer cancelled on the VNPAY page.
    call("/api/v1/payments/vnpay/return", result(ref, amount, "24", "0"))
        .andExpect(jsonPath("$.data.result").value("FAILED"))
        .andExpect(jsonPath("$.data.responseCode").value("24"));
    assertThat(paymentState(ref)).isEqualTo("FAILED");
    assertThat(state(b)).isEqualTo("PENDING");
    pay(b, "FULL", "vnp-" + UUID.randomUUID(), guest)
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.data.payUrl").value(Matchers.startsWith("https://")));
  }
}
