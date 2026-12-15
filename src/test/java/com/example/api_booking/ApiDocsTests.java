package com.example.api_booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** The Swagger page: open when switched on, missing when off. */
class ApiDocsTests {

  @Nested
  @SpringBootTest
  @AutoConfigureMockMvc
  @ActiveProfiles("test")
  @TestPropertySource(
      properties = {
        "spring.datasource.url=jdbc:h2:mem:booking_docs_on;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "springdoc.api-docs.enabled=true",
        "springdoc.swagger-ui.enabled=true"
      })
  class SwitchedOn {
    @Autowired MockMvc mvc;

    @Test
    void listsTheV1EndpointsAndTheCsrfHeader() throws Exception {
      String docs =
          mvc.perform(get("/v3/api-docs"))
              .andExpect(status().isOk())
              .andReturn()
              .getResponse()
              .getContentAsString(StandardCharsets.UTF_8);
      Map<String, Object> paths = JsonPath.read(docs, "$.paths");
      assertThat(paths).containsKeys("/api/v1/hotels", "/api/v1/bookings", "/api/v1/admin/rooms/{id}");
      assertThat(paths.keySet()).allMatch(p -> p.startsWith("/api/v1/"));
      assertThat(JsonPath.<String>read(docs, "$.components.securitySchemes.csrf.name")).isEqualTo("X-CSRF-TOKEN");
    }

    @Test
    void pageOpensWithoutLogin() throws Exception {
      mvc.perform(get("/swagger-ui.html")).andExpect(status().is3xxRedirection());
      mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isOk());
    }
  }

  @Nested
  @SpringBootTest
  @AutoConfigureMockMvc
  @ActiveProfiles("test")
  @TestPropertySource(
      properties = {
        "spring.datasource.url=jdbc:h2:mem:booking_docs_off;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false"
      })
  class SwitchedOff {
    @Autowired MockMvc mvc;

    @Test
    void nothingIsPublished() throws Exception {
      mvc.perform(get("/v3/api-docs")).andExpect(status().isNotFound());
      mvc.perform(get("/swagger-ui.html")).andExpect(status().isNotFound());
      mvc.perform(get("/swagger-ui/index.html")).andExpect(status().isNotFound());
    }
  }
}
