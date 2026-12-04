package com.example.api_booking.repository;

import com.example.api_booking.common.exception.BusinessException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Payment requests, bank events and refunds. Rules live in PaymentService and BookingService. */
@Repository
public class PaymentRepository {
  private final JdbcTemplate db;

  public PaymentRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record Payment(
      long id,
      long bookingId,
      String provider,
      String reference,
      String transactionId,
      BigDecimal amount,
      String currency,
      String status,
      String option,
      String reviewReason,
      boolean applied,
      BigDecimal receivedAmount,
      Instant expiresAt,
      Instant paidAt,
      Instant createdAt) {}

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static final RowMapper<Payment> MAPPER =
      (r, n) ->
          new Payment(
              r.getLong("id"),
              r.getLong("booking_id"),
              r.getString("provider"),
              r.getString("merchant_reference"),
              r.getString("provider_transaction_id"),
              r.getBigDecimal("amount"),
              r.getString("currency"),
              r.getString("status"),
              r.getString("payment_option"),
              r.getString("review_reason"),
              r.getBoolean("applied_to_booking"),
              r.getBigDecimal("received_amount"),
              instant(r.getTimestamp("expires_at")),
              instant(r.getTimestamp("paid_at")),
              instant(r.getTimestamp("created_at")));

  public Optional<Payment> find(long id, boolean lock) {
    return db.query("select * from payments where id=?" + (lock ? " for update" : ""), MAPPER, id)
        .stream()
        .findFirst();
  }

  public Optional<Payment> byReference(String reference) {
    return db.query(
            "select * from payments where provider='VIETQR' and merchant_reference=?",
            MAPPER,
            reference)
        .stream()
        .findFirst();
  }

  public Optional<Payment> byKey(long booking, String key) {
    return db.query("select * from payments where booking_id=? and request_key=?", MAPPER, booking, key)
        .stream()
        .findFirst();
  }

  public List<Payment> forBooking(long booking) {
    return db.query("select * from payments where booking_id=? order by id", MAPPER, booking);
  }

  public long create(
      long booking, String option, BigDecimal amount, String reference, String key, Instant expires) {
    return InsertSupport.insert(
        db,
        "insert into payments(booking_id,provider,merchant_reference,amount,currency,request_key,"
            + "payment_option,expires_at) values(?,'VIETQR',?,?,'VND',?,?,?)",
        booking,
        reference,
        amount,
        key,
        option,
        expires == null ? null : Timestamp.from(expires));
  }

  /**
   * Records received money. {@code applied} false keeps it off the booking total (late, duplicate
   * or extra transfer) and {@code review} tells staff why. False when it was already recorded.
   */
  public boolean paid(
      long id, String transaction, BigDecimal received, boolean applied, String review, Long by) {
    return db.update(
            "update payments set status='PAID',provider_transaction_id=?,received_amount=?,"
                + "applied_to_booking=?,review_reason=?,confirmed_by=?,paid_at=current_timestamp,"
                + "updated_at=current_timestamp where id=? and status in ('PENDING','EXPIRED')",
            transaction,
            received,
            applied,
            review,
            by,
            id)
        == 1;
  }

  /** The bank reported a different amount: keep the request open and flag it for staff. */
  public void mismatch(long id, BigDecimal received, String transaction) {
    db.update(
        "update payments set review_reason='AMOUNT_MISMATCH',received_amount=?,"
            + "provider_transaction_id=coalesce(provider_transaction_id,?),updated_at=current_timestamp"
            + " where id=? and status in ('PENDING','EXPIRED')",
        received,
        transaction,
        id);
  }

  /** Open requests of a booking stop being payable (booking cancelled or expired). */
  public void expireOpen(long booking) {
    db.update(
        "update payments set status='EXPIRED',updated_at=current_timestamp where booking_id=? and"
            + " status='PENDING'",
        booking);
  }

  /** First delivery of a bank event; false when the same event arrived before. */
  public boolean firstEvent(long payment, String provider, String key) {
    try {
      db.update(
          "insert into payment_events(payment_id,provider,event_key) values(?,?,?)",
          payment,
          provider,
          key);
      return true;
    } catch (DuplicateKeyException e) {
      return false;
    }
  }

  public BigDecimal appliedTotal(long booking) {
    return db.queryForObject(
        "select coalesce(sum(amount),0) from payments where booking_id=? and status='PAID' and"
            + " applied_to_booking=true",
        BigDecimal.class,
        booking);
  }

  // ---- Refunds ----

  public record Refund(
      long id,
      long paymentId,
      long bookingId,
      BigDecimal amount,
      String reason,
      String status,
      String reference,
      Instant createdAt,
      Instant refundedAt) {}

  private static final RowMapper<Refund> REFUND =
      (r, n) ->
          new Refund(
              r.getLong("id"),
              r.getLong("payment_id"),
              r.getLong("booking_id"),
              r.getBigDecimal("amount"),
              r.getString("reason"),
              r.getString("status"),
              r.getString("provider_refund_id"),
              instant(r.getTimestamp("created_at")),
              instant(r.getTimestamp("refunded_at")));

  private static final String REFUNDS =
      "select r.*, p.booking_id from refunds r join payments p on p.id=r.payment_id";

  public List<Refund> refundsForBooking(long booking) {
    return db.query(REFUNDS + " where p.booking_id=? order by r.id", REFUND, booking);
  }

  public Optional<Refund> refund(long id, boolean lock) {
    if (lock) db.query("select id from refunds where id=? for update", (r, n) -> 0, id);
    return db.query(REFUNDS + " where r.id=?", REFUND, id).stream().findFirst();
  }

  /** One refund per payment (unique payment_id); returns empty when it already exists. */
  public Optional<Long> requestRefund(Payment payment, String reason, Long by) {
    if (!db.queryForList("select id from refunds where payment_id=?", Long.class, payment.id())
        .isEmpty()) return Optional.empty();
    return Optional.of(
        InsertSupport.insert(
            db,
            "insert into refunds(payment_id,idempotency_key,amount,reason,requested_by)"
                + " values(?,?,?,?,?)",
            payment.id(),
            "RF-" + payment.reference(),
            payment.amount(),
            reason,
            by));
  }

  public static BusinessException missing() {
    return new BusinessException(404, "PAYMENT_NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
  }
}
