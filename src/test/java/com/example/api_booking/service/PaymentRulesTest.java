package com.example.api_booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.example.api_booking.repository.BookingRepository.BookingRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Money rules and payment formats that need no database. */
class PaymentRulesTest {
  private static final Instant NOW = Instant.parse("2026-12-16T03:00:00Z");

  // ---- Deposit, hold and transfer content ----

  @ParameterizedTest
  @CsvSource({"1000000, 300000", "1250000, 375000", "1001000, 300000", "1005000, 302000", "1000, 0", "0, 0"})
  void deposit_isThirtyPercentToTheNearestThousand(BigDecimal total, BigDecimal expected) {
    assertThat(PaymentService.deposit(total)).isEqualByComparingTo(expected);
  }

  private static BookingRow booking(String status, Instant holdUntil) {
    var b = mock(BookingRow.class);
    when(b.status()).thenReturn(status);
    when(b.holdExpiresAt()).thenReturn(holdUntil);
    return b;
  }

  @Test
  void payable_onlyWhilePendingAndHeld() {
    assertThat(PaymentService.payable(booking("PENDING", NOW.plusSeconds(1)), NOW)).isTrue();
    assertThat(PaymentService.payable(booking("PENDING", null), NOW)).isTrue();
    assertThat(PaymentService.payable(booking("PENDING", NOW), NOW)).isFalse();
    assertThat(PaymentService.payable(booking("CONFIRMED", null), NOW)).isFalse();
    assertThat(PaymentService.payable(booking("CANCELLED", NOW.plusSeconds(60)), NOW)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"WBOTTABCD2345", "CT DEN wbottabcd2345 NGUYEN VAN A", "MBVCB.1.WBOTT ABCD 2345.CT tu 007"})
  void referenceIn_findsTheReferenceBanksReformat(String content) {
    assertThat(PaymentService.referenceIn(content)).contains("WBOTTABCD2345");
  }

  @Test
  void referenceIn_withoutAReference_isEmpty() {
    assertThat(PaymentService.referenceIn(null)).isEmpty();
    assertThat(PaymentService.referenceIn("")).isEmpty();
    assertThat(PaymentService.referenceIn("WBOTT123")).isEmpty();
  }

  // ---- VietQR ----

  @Test
  void vietQr_crcMatchesThePublishedCheckValue() {
    assertThat(VietQr.crc("123456789")).isEqualTo("29B1");
  }

  @Test
  void vietQr_payloadCarriesAccountAmountAndContent() {
    String qr = VietQr.payload("970436", "0071001234567", new BigDecimal("300000.00"), "WBOTTABCD2345");
    assertThat(qr)
        .startsWith("000201010212")
        .contains("0006970436", "01130071001234567", "5406300000", "0813WBOTTABCD2345");
    assertThat(VietQr.crc(qr.substring(0, qr.length() - 4))).isEqualTo(qr.substring(qr.length() - 4));
  }

  @Test
  void vietQr_fractionOfADongOrLongContent_isRefused() {
    assertThatThrownBy(() -> VietQr.payload("970436", "1", new BigDecimal("0.5"), "A"))
        .isInstanceOf(ArithmeticException.class);
    assertThatThrownBy(() -> VietQr.payload("970436", "1", BigDecimal.ONE, "A".repeat(100)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // ---- VNPAY ----

  @Test
  void vnpay_signatureMatchesTheRfc4231TestVector() {
    assertThat(Vnpay.sign("Jefe", "what do ya want for nothing?"))
        .isEqualTo(
            "164b7a7bfcf819e2e395fbe73b56e0a387bd64222e831fd610270cd7ea250554"
                + "9758bf75c05a994a6d034f65f8f0e6fdcaeab1a34d4a6b4b636e070a38bce737");
  }

  @Test
  void vnpay_amountsAreHundredths() {
    assertThat(Vnpay.amount(new BigDecimal("300000.00"))).isEqualTo("30000000");
    assertThat(Vnpay.amountOf("30000000")).isEqualByComparingTo("300000");
  }

  @Test
  void vnpay_timeIsVietnamTime() {
    assertThat(Vnpay.time(Instant.parse("2026-12-15T17:30:00Z"))).isEqualTo("20261216003000");
  }

  @Test
  void vnpay_signsSortedEncodedFieldsWithoutEmptyOnes() {
    var fields = new HashMap<String, String>();
    fields.put("vnp_TxnRef", "WBOTT1");
    fields.put("vnp_OrderInfo", "Thanh toan don 1");
    fields.put("vnp_BankCode", "");
    fields.put("vnp_SecureHash", "abc");
    fields.put("other", "x");
    assertThat(Vnpay.canonical(fields)).isEqualTo("vnp_OrderInfo=Thanh+toan+don+1&vnp_TxnRef=WBOTT1");
  }

  @Test
  void vnpay_verify_acceptsOnlyUntouchedFields() {
    var signed = new HashMap<>(Map.of("vnp_TxnRef", "WBOTT1", "vnp_Amount", "100"));
    signed.put("vnp_SecureHash", Vnpay.sign("secret", Vnpay.canonical(signed)).toUpperCase());
    assertThat(Vnpay.verify("secret", signed)).isTrue();
    assertThat(Vnpay.verify("other", signed)).isFalse();
    assertThat(Vnpay.verify("", signed)).isFalse();
    signed.put("vnp_Amount", "1");
    assertThat(Vnpay.verify("secret", signed)).isFalse();
    signed.remove("vnp_SecureHash");
    assertThat(Vnpay.verify("secret", signed)).isFalse();
  }
}
