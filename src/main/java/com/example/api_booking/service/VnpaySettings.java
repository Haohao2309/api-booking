package com.example.api_booking.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * VNPAY merchant settings, from environment variables only. VNPAY payment stays off until it is
 * enabled and the terminal code, hash secret and return page are set.
 */
@Component
public class VnpaySettings {
  private final boolean enabled;
  private final String tmnCode;
  private final String hashSecret;
  private final String payUrl;
  private final String returnUrl;

  public VnpaySettings(
      @Value("${app.vnpay.enabled:false}") boolean enabled,
      @Value("${app.vnpay.tmn-code:}") String tmnCode,
      @Value("${app.vnpay.hash-secret:}") String hashSecret,
      @Value("${app.vnpay.pay-url:https://sandbox.vnpayment.vn/paymentv2/vpcpay.html}") String payUrl,
      @Value("${app.vnpay.return-url:}") String returnUrl) {
    this.enabled = enabled;
    this.tmnCode = tmnCode.strip();
    this.hashSecret = hashSecret.strip();
    this.payUrl = payUrl.strip();
    this.returnUrl = returnUrl.strip();
  }

  public boolean ready() {
    return enabled
        && tmnCode.matches("[A-Za-z0-9]{4,20}")
        && !hashSecret.isEmpty()
        && payUrl.startsWith("https://")
        && returnUrl.matches("https?://.+");
  }

  public String tmnCode() {
    return tmnCode;
  }

  String hashSecret() {
    return hashSecret;
  }

  public String payUrl() {
    return payUrl;
  }

  public String returnUrl() {
    return returnUrl;
  }
}
