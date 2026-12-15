package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.api_booking.service.CloudinarySettings;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Cloudinary upload tickets: correct signature, ADMIN only, secret never sent to the browser. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_images;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "app.cloudinary.cloud-name=demo-cloud",
      "app.cloudinary.api-key=1234",
      "app.cloudinary.api-secret=test-cloudinary-secret",
      "app.cloudinary.folder=stayly"
    })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ImageUploadApiTests {
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;

  MockHttpSession admin;
  MockHttpSession reception;

  private ResultActions json(String path, MockHttpSession session, String body) throws Exception {
    var request = post(path);
    if (session != null) request.session(session);
    return mvc.perform(request.with(csrf()).contentType("application/json").content(body));
  }

  private MockHttpSession account(String email, String role) throws Exception {
    json(
            "/api/v1/auth/register",
            null,
            "{\"fullName\":\"Người thử\",\"email\":\"" + email
                + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}")
        .andExpect(status().isCreated());
    long id = db.queryForObject("select id from app_users where email=?", Long.class, email);
    db.update("update app_users set role=? where id=?", role, id);
    db.update("delete from user_roles where user_id=?", id);
    db.update("insert into user_roles(user_id,role_id) select ?,id from roles where name=?", id, role);
    return (MockHttpSession)
        json("/api/v1/auth/login", null, "{\"email\":\"" + email + "\",\"password\":\"password-1\"}")
            .andExpect(status().isOk())
            .andReturn()
            .getRequest()
            .getSession(false);
  }

  @BeforeAll
  void accounts() throws Exception {
    admin = account("images-admin@test.vn", "ADMIN");
    reception = account("images-desk@test.vn", "RECEPTIONIST");
  }

  private ResultActions ticket(MockHttpSession session, String purpose) throws Exception {
    return json("/api/v1/admin/images/upload-ticket", session, "{\"purpose\":\"" + purpose + "\"}");
  }

  @Test
  void signsEveryFieldTheBrowserSends() throws Exception {
    String body =
        ticket(admin, "ROOM")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.uploadUrl").value("https://api.cloudinary.com/v1_1/demo-cloud/image/upload"))
            .andExpect(jsonPath("$.data.maxBytes").value(10485760))
            .andReturn()
            .getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
    assertThat(body).doesNotContain("test-cloudinary-secret");

    Map<String, String> f = JsonPath.read(body, "$.data.fields");
    assertThat(f).containsOnlyKeys(
        "allowed_formats", "api_key", "asset_folder", "public_id", "signature", "timestamp", "transformation");
    assertThat(f.get("api_key")).isEqualTo("1234");
    assertThat(f.get("asset_folder")).isEqualTo("stayly/rooms");
    assertThat(f.get("public_id")).matches("stayly/rooms/[0-9a-f-]{36}");
    assertThat(Long.parseLong(f.get("timestamp"))).isBetween(
        Instant.now().getEpochSecond() - 60, Instant.now().getEpochSecond());
    String signed =
        "allowed_formats=jpg,png,webp&asset_folder=stayly/rooms&public_id=" + f.get("public_id") + "&timestamp=" + f.get("timestamp")
            + "&transformation=c_limit,h_1600,w_1600,q_auto" + "test-cloudinary-secret";
    assertThat(f.get("signature")).isEqualTo(
        HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(signed.getBytes(StandardCharsets.UTF_8))));
  }

  @Test
  void everyTicketHasItsOwnName() throws Exception {
    String first = ticket(admin, "SERVICE").andReturn().getResponse().getContentAsString();
    String second = ticket(admin, "SERVICE").andReturn().getResponse().getContentAsString();
    assertThat(JsonPath.<String>read(first, "$.data.fields.public_id"))
        .startsWith("stayly/services/")
        .isNotEqualTo(JsonPath.<String>read(second, "$.data.fields.public_id"));
  }

  @Test
  void onlyAdminsAndKnownPurposes() throws Exception {
    ticket(null, "ROOM").andExpect(status().isUnauthorized());
    ticket(reception, "ROOM").andExpect(status().isForbidden());
    ticket(admin, "../other").andExpect(status().isBadRequest());
    json("/api/v1/admin/images/upload-ticket", admin, "{}").andExpect(status().isBadRequest());
  }

  @Test
  void settingsMustBeComplete() {
    assertThat(new CloudinarySettings("demo", "1234", "secret", "stayly").ready()).isTrue();
    assertThat(new CloudinarySettings("demo", "1234", "", "stayly").ready()).isFalse();
    assertThat(new CloudinarySettings("", "1234", "secret", "stayly").ready()).isFalse();
    assertThat(new CloudinarySettings("demo/../x", "1234", "secret", "stayly").ready()).isFalse();
  }
}
