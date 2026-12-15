package com.example.api_booking.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Title and CSRF header of the Swagger page; the endpoints come from the controllers. */
@Configuration
public class OpenApiConfig {
  private static final String CSRF = "csrf";

  @Bean
  OpenAPI openApi() {
    return new OpenAPI()
        .info(
            new Info()
                .title("Web Booking API")
                .version("v1")
                .description(
                    """
                    Đăng nhập bằng cookie phiên, không dùng JWT. Để thử POST/PUT/PATCH/DELETE:

                    1. Gọi `GET /api/v1/auth/csrf`, chép `data.token`.
                    2. Bấm **Authorize**, dán token rồi gọi `POST /api/v1/auth/login`.
                    3. Đăng nhập xong phiên đổi: gọi lại bước 1 và dán token mới.

                    Mọi response có dạng `{ success, message, data, status }`; chi tiết ở \
                    `docs/API-CONTRACT.md`."""))
        .components(
            new Components()
                .addSecuritySchemes(
                    CSRF,
                    new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .in(SecurityScheme.In.HEADER)
                        .name("X-CSRF-TOKEN")
                        .description("data.token của GET /api/v1/auth/csrf")))
        .addSecurityItem(new SecurityRequirement().addList(CSRF));
  }
}
