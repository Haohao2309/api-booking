package com.example.api_booking.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Receiving bank account and webhook key, from environment variables only. Online payment is off
 * until the account is set; the bank webhook is off until its key is set.
 */
@Component
public class BankTransferSettings {
  private final String bankBin;
  private final String bankName;
  private final String accountNumber;
  private final String accountName;
  private final String webhookKey;
  private final int holdMinutes;

  public BankTransferSettings(
      @Value("${app.payment.bank-bin:}") String bankBin,
      @Value("${app.payment.bank-name:}") String bankName,
      @Value("${app.payment.account-number:}") String accountNumber,
      @Value("${app.payment.account-name:}") String accountName,
      @Value("${app.payment.webhook-key:}") String webhookKey,
      @Value("${app.booking.hold-minutes:15}") int holdMinutes) {
    this.bankBin = bankBin.strip();
    this.bankName = bankName.strip();
    this.accountNumber = accountNumber.replace(" ", "");
    this.accountName = accountName.strip();
    this.webhookKey = webhookKey.strip();
    if (holdMinutes < 5 || holdMinutes > 60)
      throw new IllegalStateException("app.booking.hold-minutes must be 5–60");
    this.holdMinutes = holdMinutes;
  }

  public boolean ready() {
    return bankBin.matches("\\d{6}") && accountNumber.matches("[0-9A-Za-z]{4,19}") && !accountName.isBlank();
  }

  public String bankBin() {
    return bankBin;
  }

  public String bankName() {
    return bankName.isBlank() ? bankBin : bankName;
  }

  public String accountNumber() {
    return accountNumber;
  }

  public String accountName() {
    return accountName;
  }

  public int holdMinutes() {
    return holdMinutes;
  }

  /** Constant-time check of the webhook key; always false while no key is configured. */
  public boolean webhookKeyMatches(String presented) {
    if (webhookKey.isEmpty() || presented == null) return false;
    return java.security.MessageDigest.isEqual(
        webhookKey.getBytes(java.nio.charset.StandardCharsets.UTF_8),
        presented.strip().getBytes(java.nio.charset.StandardCharsets.UTF_8));
  }
}
