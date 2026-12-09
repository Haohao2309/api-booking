package com.example.api_booking.config;

import com.example.api_booking.repository.AppUserRepository;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

@Configuration
@EnableMethodSecurity
public class SecurityConfig {
  @Bean
  SecurityFilterChain securityFilterChain(
      HttpSecurity http, com.example.api_booking.repository.UserRepository accountUsers)
      throws Exception {
    return http.cors(Customizer.withDefaults())
        .addFilterBefore(
            new AccountSessionFilter(accountUsers),
            org.springframework.security.web.access.intercept.AuthorizationFilter.class)
        // The bank webhook is server-to-server and checks its own key instead of a CSRF token.
        .csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/payments/bank-transfers/webhook"))
        .formLogin(AbstractHttpConfigurer::disable)
        .httpBasic(AbstractHttpConfigurer::disable)
        .logout(AbstractHttpConfigurer::disable)
        .requestCache(AbstractHttpConfigurer::disable)
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers(
                        HttpMethod.GET, "/api/health", "/api/auth/csrf", "/api/v1/auth/csrf")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/auth/login", "/api/auth/register")
                    .permitAll()
                    // Public but still CSRF-protected, like login/register.
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/auth/forgot-password",
                        "/api/auth/verify-reset-code",
                        "/api/auth/reset-password",
                        "/api/v1/auth/forgot-password",
                        "/api/v1/auth/verify-reset-code",
                        "/api/v1/auth/reset-password")
                    .permitAll()
                    // Public read-only catalog.
                    .requestMatchers(
                        HttpMethod.GET,
                        "/api/v1/rooms",
                        "/api/v1/rooms/*",
                        "/api/v1/services",
                        "/api/v1/suggestions",
                        "/api/v1/hotels",
                        "/api/v1/hotels/*",
                        "/api/v1/hotels/*/room-types",
                        "/api/v1/room-types/*",
                        "/api/v1/destinations")
                    .permitAll()
                    .requestMatchers(HttpMethod.GET, "/api/rooms", "/api/rooms/*")
                    .permitAll()
                    .requestMatchers(HttpMethod.POST, "/api/v1/payments/bank-transfers/webhook")
                    .permitAll()
                    .requestMatchers("/api/admin/**")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/rooms")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.PATCH, "/api/rooms/*")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.DELETE, "/api/rooms/*")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/bookings")
                    .hasAnyRole("ADMIN", "RECEPTIONIST")
                    .requestMatchers(HttpMethod.POST, "/api/bookings")
                    .hasRole("CUSTOMER")
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/bookings/*/confirm",
                        "/api/bookings/*/check-in",
                        "/api/bookings/*/check-out")
                    .hasAnyRole("ADMIN", "RECEPTIONIST")
                    // Booking v1: services check ownership; GET /{id} and cancel need a login.
                    .requestMatchers(HttpMethod.POST, "/api/v1/bookings")
                    .hasRole("CUSTOMER")
                    .requestMatchers(HttpMethod.GET, "/api/v1/bookings/me")
                    .hasRole("CUSTOMER")
                    .requestMatchers(HttpMethod.POST, "/api/v1/bookings/*/payments")
                    .hasRole("CUSTOMER")
                    // Reconciliation desk: staff read; the service lets only ADMIN record money.
                    .requestMatchers(HttpMethod.GET, "/api/v1/payments", "/api/v1/refunds")
                    .hasAnyRole("ADMIN", "RECEPTIONIST")
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/payments/*/confirm",
                        "/api/v1/payments/*/refund",
                        "/api/v1/refunds/*/complete")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.GET, "/api/v1/bookings")
                    .hasAnyRole("ADMIN", "RECEPTIONIST")
                    .requestMatchers(
                        HttpMethod.POST,
                        "/api/v1/bookings/*/confirm",
                        "/api/v1/bookings/*/check-in",
                        "/api/v1/bookings/*/check-out")
                    .hasAnyRole("ADMIN", "RECEPTIONIST")
                    .anyRequest()
                    .authenticated())
        .exceptionHandling(
            errors ->
                errors
                    .authenticationEntryPoint(
                        (request, response, exception) -> {
                          response.setStatus(401);
                          response.setContentType("application/json;charset=UTF-8");
                          response
                              .getWriter()
                              .write(
                                  "{\"success\":false,\"message\":\"Authentication"
                                      + " required\",\"data\":{\"code\":\"AUTHENTICATION_REQUIRED\"},\"status\":401}");
                        })
                    .accessDeniedHandler(
                        (request, response, exception) -> {
                          response.setStatus(403);
                          response.setContentType("application/json;charset=UTF-8");
                          response
                              .getWriter()
                              .write(
                                  "{\"success\":false,\"message\":\"Access denied or invalid CSRF"
                                      + " token\",\"data\":{\"code\":\"ACCESS_DENIED_OR_CSRF_INVALID\"},\"status\":403}");
                        }))
        .build();
  }

  @Bean
  PasswordEncoder passwordEncoder() {
    return new BCryptPasswordEncoder();
  }

  @Bean
  UserDetailsService userDetailsService(AppUserRepository users) {
    return username ->
        users
            .findByEmailIgnoreCase(username)
            .map(
                user ->
                    User.withUsername(user.getEmail())
                        .password(user.getPasswordHash())
                        .roles(user.getRole().name())
                        .disabled(!user.isEnabled())
                        .build())
            .orElseThrow(
                () ->
                    new org.springframework.security.core.userdetails.UsernameNotFoundException(
                        "Account not found"));
  }

  @Bean
  CorsConfigurationSource corsConfigurationSource(
      @Value("${app.cors.allowed-origins}") String origins) {
    var config = new CorsConfiguration();
    config.setAllowedOrigins(
        Arrays.stream(origins.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList());
    config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
    config.setAllowedHeaders(
        List.of("Content-Type", "X-CSRF-TOKEN", "Idempotency-Key", "If-Match"));
    config.setAllowCredentials(true);
    config.setExposedHeaders(List.of("ETag", "Location"));
    config.setMaxAge(3600L);
    var source = new UrlBasedCorsConfigurationSource();
    source.registerCorsConfiguration("/api/**", config);
    return source;
  }
}
