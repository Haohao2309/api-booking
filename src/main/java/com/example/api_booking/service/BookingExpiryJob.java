package com.example.api_booking.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Expires unpaid holds; each booking in its own transaction so one failure does not stop the rest. */
@Component
public class BookingExpiryJob {
  private static final Logger log = LoggerFactory.getLogger(BookingExpiryJob.class);

  private final BookingService bookings;

  public BookingExpiryJob(BookingService bookings) {
    this.bookings = bookings;
  }

  @Scheduled(
      initialDelayString = "${app.jobs.expiry-delay-ms:30000}",
      fixedDelayString = "${app.jobs.expiry-delay-ms:30000}")
  public void run() {
    for (long id : bookings.overdue(100)) {
      try {
        bookings.expire(id);
      } catch (RuntimeException e) {
        log.warn("Booking {} expiry failed type={}", id, e.getClass().getName());
      }
    }
  }
}
