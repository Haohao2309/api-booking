package com.example.api_booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.api_booking.repository.NotificationRepository;
import com.example.api_booking.repository.NotificationRepository.Delivery;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/** Outgoing mail: the booking outbox and the reset code. No SMTP server is used. */
@ExtendWith(MockitoExtension.class)
class MailTest {
  private static final String FROM = "no-reply@example.test";
  private static final Delivery FIRST = new Delivery(1, "a@example.test", "Đơn WBO1", "Nội dung 1", 0, "t1");
  private static final Delivery SECOND = new Delivery(2, "b@example.test", "Đơn WBO2", "Nội dung 2", 0, "t2");

  @Mock NotificationRepository outbox;
  @Mock ObjectProvider<JavaMailSender> sender;
  @Mock JavaMailSender smtp;

  @Test
  void dispatcher_sendsEachQueuedMailOnce() {
    when(sender.getIfAvailable()).thenReturn(smtp);
    when(outbox.claim()).thenReturn(FIRST, SECOND, null);
    new NotificationDispatcher(outbox, sender, true, FROM).run();
    var sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(smtp, times(2)).send(sent.capture());
    assertThat(sent.getAllValues().getFirst().getTo()).containsExactly("a@example.test");
    assertThat(sent.getAllValues().getFirst().getSubject()).isEqualTo("Đơn WBO1");
    verify(outbox).sent(FIRST);
    verify(outbox).sent(SECOND);
  }

  @Test
  void dispatcher_oneFailure_doesNotStopTheOthers() {
    when(sender.getIfAvailable()).thenReturn(smtp);
    when(outbox.claim()).thenReturn(FIRST, SECOND, null);
    doThrow(new MailSendException("SMTP")).doNothing().when(smtp).send(any(SimpleMailMessage.class));
    new NotificationDispatcher(outbox, sender, true, FROM).run();
    verify(outbox).failed(FIRST);
    verify(outbox, never()).sent(FIRST);
    verify(outbox).sent(SECOND);
  }

  @Test
  void dispatcher_mailOffOrNoSender_leavesTheQueue() {
    new NotificationDispatcher(outbox, sender, false, FROM).run();
    new NotificationDispatcher(outbox, sender, true, " ").run();
    verifyNoInteractions(outbox);
  }

  @Test
  void resetMailer_sendsTheCodeToTheOwner() {
    when(sender.getIfAvailable()).thenReturn(smtp);
    doNothing().when(smtp).send(any(SimpleMailMessage.class));
    new PasswordResetMailer(sender, true, FROM).send("a@example.test", "012345");
    var sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(smtp).send(sent.capture());
    assertThat(sent.getValue().getTo()).containsExactly("a@example.test");
    assertThat(sent.getValue().getText()).contains("012345");
  }

  @Test
  void resetMailer_mailOff_sendsNothing() {
    new PasswordResetMailer(sender, false, FROM).send("a@example.test", "012345");
    verifyNoInteractions(sender, smtp);
  }

  @Test
  void resetMailer_smtpFailure_isNotThrownToTheCaller() {
    when(sender.getIfAvailable()).thenReturn(smtp);
    doThrow(new MailSendException("SMTP")).when(smtp).send(any(SimpleMailMessage.class));
    assertThatCode(() -> new PasswordResetMailer(sender, true, FROM).send("a@example.test", "012345"))
        .doesNotThrowAnyException();
  }

  @Test
  void notifier_queuesOneKeyPerEventWithTheAmount() {
    var notifier = new Notifier(outbox);
    notifier.booking(3, "WBO3", "a@example.test", "BOOKING_CREATED");
    notifier.money(3, "WBO3", "a@example.test", "PAYMENT_RECEIVED", "P9", new BigDecimal("1250000"));
    verify(outbox).enqueue(3, "WBO3", "a@example.test", "BOOKING_CREATED", "BOOKING_CREATED:3", null);
    verify(outbox)
        .enqueue(3, "WBO3", "a@example.test", "PAYMENT_RECEIVED", "PAYMENT_RECEIVED:P9", "1.250.000 ₫");
  }
}
