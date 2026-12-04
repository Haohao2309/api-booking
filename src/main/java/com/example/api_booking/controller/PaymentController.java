package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.service.BankTransferSettings;
import com.example.api_booking.service.PaymentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class PaymentController {
  private final PaymentService payments;
  private final BankTransferSettings bank;

  public PaymentController(PaymentService payments, BankTransferSettings bank) {
    this.payments = payments;
    this.bank = bank;
  }

  public record StartRequest(@NotBlank String option) {}

  /** Customer opens a VietQR payment request for their booking (FULL or DEPOSIT). */
  @PostMapping("/api/v1/bookings/{id}/payments")
  public ResponseEntity<?> start(
      @PathVariable long id,
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @Valid @RequestBody StartRequest body) {
    var result = payments.start(id, body.option(), key);
    var response =
        result.created()
            ? ApiResponse.success("Đã tạo yêu cầu thanh toán", result.payment(), 201)
            : ApiResponse.ok(result.payment());
    return ResponseEntity.status(response.status()).body(response);
  }

  @GetMapping("/api/v1/payments/{id}")
  public Object get(@PathVariable long id) {
    return ApiResponse.ok(payments.get(id));
  }

  /**
   * Incoming-transfer notification from the bank-statement service (SePay format). Public, no
   * CSRF; authenticated by the shared key in {@code Authorization: Apikey <key>}.
   */
  public record BankWebhook(
      Long id,
      String gateway,
      String accountNumber,
      String code,
      String content,
      String transferType,
      BigDecimal transferAmount,
      String referenceCode) {}

  @PostMapping("/api/v1/payments/bank-transfers/webhook")
  public ResponseEntity<?> webhook(
      @RequestHeader(value = "Authorization", required = false) String authorization,
      @RequestBody BankWebhook body) {
    String presented =
        authorization != null && authorization.regionMatches(true, 0, "Apikey ", 0, 7)
            ? authorization.substring(7)
            : null;
    if (!bank.webhookKeyMatches(presented))
      throw new BusinessException(401, "WEBHOOK_UNAUTHORIZED", "Sai khóa webhook");
    if (body.id() == null || body.transferAmount() == null)
      throw BusinessException.invalid("Thiếu mã giao dịch hoặc số tiền");
    String result = "IGNORED";
    if ("in".equalsIgnoreCase(body.transferType())) {
      var reference =
          PaymentService.referenceIn(body.code()).or(() -> PaymentService.referenceIn(body.content()));
      if (reference.isPresent())
        result =
            payments.receive(
                new PaymentService.BankEvent(
                    String.valueOf(body.id()),
                    reference.get(),
                    body.transferAmount(),
                    body.referenceCode() == null || body.referenceCode().isBlank()
                        ? "SEPAY-" + body.id()
                        : body.referenceCode(),
                    body.accountNumber()));
      else result = "UNKNOWN_REFERENCE";
    }
    return ResponseEntity.ok(ApiResponse.success("Đã nhận", Map.of("result", result), 200));
  }
}
