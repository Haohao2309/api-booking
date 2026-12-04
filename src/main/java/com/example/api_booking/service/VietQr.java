package com.example.api_booking.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

/**
 * VietQR (NAPAS EMVCo) payload for a bank transfer with a fixed amount and transfer content. Any
 * Vietnamese banking app can scan it; the frontend only draws the string as a QR code.
 */
public final class VietQr {
  private VietQr() {}

  public static String payload(String bankBin, String account, BigDecimal amount, String content) {
    String beneficiary = field("00", bankBin) + field("01", account);
    String merchant = field("00", "A000000727") + field("01", beneficiary) + field("02", "QRIBFTTA");
    String body =
        field("00", "01")
            + field("01", "12")
            + field("38", merchant)
            + field("53", "704")
            + field("54", amount.setScale(0, java.math.RoundingMode.UNNECESSARY).toPlainString())
            + field("58", "VN")
            + field("62", field("08", content))
            + "6304";
    return body + crc(body);
  }

  private static String field(String id, String value) {
    int length = value.getBytes(StandardCharsets.UTF_8).length;
    if (length > 99) throw new IllegalArgumentException("QR field too long");
    return id + String.format("%02d", length) + value;
  }

  /** CRC-16/CCITT-FALSE, as EMVCo requires. */
  static String crc(String data) {
    int crc = 0xFFFF;
    for (byte b : data.getBytes(StandardCharsets.UTF_8)) {
      crc ^= (b & 0xFF) << 8;
      for (int i = 0; i < 8; i++) crc = (crc & 0x8000) != 0 ? (crc << 1) ^ 0x1021 : crc << 1;
      crc &= 0xFFFF;
    }
    return String.format("%04X", crc);
  }
}
