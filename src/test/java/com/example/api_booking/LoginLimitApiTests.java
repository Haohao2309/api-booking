package com.example.api_booking;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** Password guessing is stopped with 429 after three wrong passwords (limit set low here). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:booking_login_limit;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "spring.datasource.driver-class-name=org.h2.Driver",
      "spring.datasource.username=sa",
      "spring.datasource.password=",
      "app.login.max-attempts=3",
      "app.login.window-minutes=15"
    })
class LoginLimitApiTests {
  @Autowired MockMvc mvc;

  private void register(String email) throws Exception {
    mvc.perform(
            post("/api/v1/auth/register")
                .with(csrf())
                .contentType("application/json")
                .content(
                    "{\"fullName\":\"Khách\",\"email\":\"" + email
                        + "\",\"password\":\"password-1\",\"confirmPassword\":\"password-1\"}"))
        .andExpect(status().isCreated());
  }

  private ResultActions login(String email, String password, String address) throws Exception {
    return mvc.perform(
        post("/api/v1/auth/login")
            .with(csrf())
            .with(
                r -> {
                  r.setRemoteAddr(address);
                  return r;
                })
            .contentType("application/json")
            .content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
  }

  @Test
  void login_afterTooManyWrongPasswords_returns429EvenWithTheRightOne() throws Exception {
    register("limit-a@example.test");
    for (int i = 0; i < 3; i++)
      login("limit-a@example.test", "sai-mat-khau", "10.0.0.1").andExpect(status().isUnauthorized());
    // Another spelling of the same email does not start a new count.
    login(" LIMIT-A@example.test".strip(), "password-1", "10.0.0.1")
        .andExpect(status().isTooManyRequests())
        .andExpect(header().exists("Retry-After"))
        .andExpect(jsonPath("$.success").value(false))
        .andExpect(jsonPath("$.data.code").value("TOO_MANY_LOGIN_ATTEMPTS"));
    // The owner is not locked out from another address.
    login("limit-a@example.test", "password-1", "10.0.0.2").andExpect(status().isOk());
  }

  @Test
  void login_unknownEmail_isLimitedTheSameWay() throws Exception {
    for (int i = 0; i < 3; i++)
      login("limit-none@example.test", "sai-mat-khau", "10.0.0.1").andExpect(status().isUnauthorized());
    login("limit-none@example.test", "sai-mat-khau", "10.0.0.1").andExpect(status().isTooManyRequests());
  }

  @Test
  void login_success_startsTheCountAgain() throws Exception {
    register("limit-b@example.test");
    for (int round = 0; round < 2; round++) {
      for (int i = 0; i < 2; i++)
        login("limit-b@example.test", "sai-mat-khau", "10.0.0.1").andExpect(status().isUnauthorized());
      login("limit-b@example.test", "password-1", "10.0.0.1").andExpect(status().isOk());
    }
  }
}
