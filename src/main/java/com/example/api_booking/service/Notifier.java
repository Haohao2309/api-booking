package com.example.api_booking.service;

import com.example.api_booking.repository.NotificationRepository;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Queues customer emails in the outbox inside the caller's transaction; NotificationDispatcher
 * sends them later, so a mail failure never rolls back a booking or payment.
 */
@Component
public class Notifier {
  private final NotificationRepository outbox;

  public Notifier(NotificationRepository outbox) {
    this.outbox = outbox;
  }

  public void booking(long booking, String code, String email, String template) {
    outbox.enqueue(booking, code, email, template, template + ":" + booking, null);
  }

  /** {@code event} makes the key unique, e.g. one email per payment or refund. */
  public void money(
      long booking, String code, String email, String template, String event, BigDecimal amount) {
    outbox.enqueue(booking, code, email, template, template + ":" + event, vnd(amount));
  }

  static String vnd(BigDecimal amount) {
    return NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN")).format(amount) + " ₫";
  }
}
