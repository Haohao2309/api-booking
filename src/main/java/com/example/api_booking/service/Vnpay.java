package com.example.api_booking.service;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * VNPAY payment protocol 2.1.0: builds the signed payment URL and checks the signature VNPAY puts
 * on the return redirect and the IPN call. Fields are sorted by name, URL-encoded (US-ASCII, space
 * as +) and signed with HMAC-SHA512 of the hash secret.
 */
public final class Vnpay {
  public static final String VERSION = "2.1.0";
  static final ZoneId ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
  private static final DateTimeFormatter TIME =
      DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZONE);

  private Vnpay() {}

  public static String time(Instant t) {
    return TIME.format(t);
  }

  /** VNPAY amounts are VND times 100, with no decimal point. */
  public static String amount(BigDecimal vnd) {
    return vnd.movePointRight(2).setScale(0, java.math.RoundingMode.UNNECESSARY).toPlainString();
  }

  public static BigDecimal amountOf(String vnpAmount) {
    return new BigDecimal(vnpAmount).movePointLeft(2);
  }

  /** Sorted, encoded {@code name=value&...} over the non-empty vnp_ fields except the hash. */
  static String canonical(Map<String, String> fields) {
    return new TreeMap<>(fields)
        .entrySet().stream()
            .filter(e -> e.getKey().startsWith("vnp_"))
            .filter(e -> !e.getKey().equals("vnp_SecureHash") && !e.getKey().equals("vnp_SecureHashType"))
            .filter(e -> e.getValue() != null && !e.getValue().isEmpty())
            .map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
            .collect(Collectors.joining("&"));
  }

  static String sign(String secret, String data) {
    try {
      var mac = Mac.getInstance("HmacSHA512");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
      return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.GeneralSecurityException e) {
      throw new IllegalStateException("HmacSHA512 unavailable", e);
    }
  }

  /** Full redirect URL with {@code vnp_SecureHash}. */
  public static String url(String payUrl, String secret, Map<String, String> fields) {
    String query = canonical(fields);
    return payUrl + "?" + query + "&vnp_SecureHash=" + sign(secret, query);
  }

  /** True when the fields carry a valid VNPAY signature (constant-time compare). */
  public static boolean verify(String secret, Map<String, String> fields) {
    String presented = fields.get("vnp_SecureHash");
    if (presented == null || secret.isEmpty()) return false;
    return MessageDigest.isEqual(
        sign(secret, canonical(fields)).getBytes(StandardCharsets.US_ASCII),
        presented.toLowerCase(java.util.Locale.ROOT).getBytes(StandardCharsets.US_ASCII));
  }

  private static String encode(String s) {
    return URLEncoder.encode(s, StandardCharsets.US_ASCII);
  }
}
