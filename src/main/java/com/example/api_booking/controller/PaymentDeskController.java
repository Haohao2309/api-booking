package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.service.PaymentDeskService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Reconciliation desk: ADMIN and RECEPTIONIST read; ADMIN records money. */
@RestController
public class PaymentDeskController {
  static final Map<String, String> SORTS = Map.of("createdAt", "created_at", "id", "id");

  private final PaymentDeskService desk;

  public PaymentDeskController(PaymentDeskService desk) {
    this.desk = desk;
  }

  static PageQuery page(int page, int size, String sort) {
    String[] parts = sort.split(",", -1);
    String column = parts.length == 2 ? SORTS.get(parts[0]) : null;
    if (column == null) throw BusinessException.invalid("Sort không hợp lệ");
    return PageQuery.of(page, size, column + "," + parts[1], SORTS.values().toArray(String[]::new));
  }

  @GetMapping("/api/v1/payments")
  public Object payments(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "createdAt,desc") String sort,
      @RequestParam(required = false) String status,
      @RequestParam(defaultValue = "false") boolean review,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(desk.payments(page(page, size, sort), blank(status), review, q));
  }

  /** Bank reference as printed on the statement: letters, digits, dot, dash, underscore. */
  public record ConfirmRequest(
      @NotBlank @Size(max = 80) @Pattern(regexp = "[A-Za-z0-9._ -]+") String transaction) {}

  @PostMapping("/api/v1/payments/{id}/confirm")
  public Object confirm(@PathVariable long id, @Valid @RequestBody ConfirmRequest body) {
    return ApiResponse.success("Đã ghi nhận chuyển khoản", desk.confirm(id, body.transaction()), 200);
  }

  public record ReasonRequest(@NotBlank @Size(max = 450) String reason) {}

  @PostMapping("/api/v1/payments/{id}/refund")
  public Object refund(@PathVariable long id, @Valid @RequestBody ReasonRequest body) {
    return ApiResponse.success("Đã tạo yêu cầu hoàn tiền", desk.refund(id, body.reason()), 200);
  }

  @GetMapping("/api/v1/refunds")
  public Object refunds(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "createdAt,desc") String sort,
      @RequestParam(required = false) String status) {
    return ApiResponse.ok(desk.refunds(page(page, size, sort), blank(status)));
  }

  public record CompleteRequest(
      @NotBlank @Size(max = 80) @Pattern(regexp = "[A-Za-z0-9._ -]+") String reference) {}

  @PostMapping("/api/v1/refunds/{id}/complete")
  public Object complete(@PathVariable long id, @Valid @RequestBody CompleteRequest body) {
    return ApiResponse.success("Đã ghi nhận hoàn tiền", desk.completeRefund(id, body.reference()), 200);
  }

  private static String blank(String value) {
    return value == null || value.isBlank() ? null : value;
  }
}
