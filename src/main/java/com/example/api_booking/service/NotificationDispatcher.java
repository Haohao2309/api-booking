package com.example.api_booking.service;

import com.example.api_booking.repository.NotificationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends queued customer emails. While mail is off they stay PENDING and go out once it is on.
 * Failures back off and stop after 5 attempts; logs never contain the recipient or the body.
 */
@Component
public class NotificationDispatcher {
  private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);
  private static final int BATCH = 20;

  private final NotificationRepository outbox;
  private final ObjectProvider<JavaMailSender> sender;
  private final boolean enabled;
  private final String from;

  public NotificationDispatcher(
      NotificationRepository outbox,
      ObjectProvider<JavaMailSender> sender,
      @Value("${app.mail.enabled:false}") boolean enabled,
      @Value("${app.mail.from:}") String from) {
    this.outbox = outbox;
    this.sender = sender;
    this.enabled = enabled;
    this.from = from;
  }

  @Scheduled(
      initialDelayString = "${app.jobs.notification-delay-ms:30000}",
      fixedDelayString = "${app.jobs.notification-delay-ms:30000}")
  public void run() {
    if (!enabled || from == null || from.isBlank()) return;
    var mail = sender.getIfAvailable();
    if (mail == null) return;
    for (int i = 0; i < BATCH; i++) {
      var delivery = outbox.claim();
      if (delivery == null) return;
      try {
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(delivery.recipient());
        message.setSubject(delivery.subject());
        message.setText(delivery.body());
        mail.send(message);
        outbox.sent(delivery);
      } catch (RuntimeException e) {
        log.warn("Notification {} failed type={}", delivery.id(), e.getClass().getName());
        outbox.failed(delivery);
      }
    }
  }
}
