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

  public Optional<Payment> byReference(String provider, String reference) {
    return db.query(
            "select * from payments where provider=? and merchant_reference=?",
            MAPPER,
            provider,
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
      long booking,
      String provider,
      String option,
      BigDecimal amount,
      String reference,
      String key,
      Instant expires) {
    return InsertSupport.insert(
        db,
        "insert into payments(booking_id,provider,merchant_reference,amount,currency,request_key,"
            + "payment_option,expires_at) values(?,?,?,?,'VND',?,?,?)",
        booking,
        provider,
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

  /** The gateway reported the payment failed or was cancelled; the customer may start another. */
  public boolean failed(long id) {
    return db.update(
            "update payments set status='FAILED',review_reason=null,updated_at=current_timestamp"
                + " where id=? and status='PENDING'",
            id)
        == 1;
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

  /** Amount of the payment already refunded or being refunded (failed refunds do not count). */
  public BigDecimal refunded(long payment) {
    return db.queryForObject(
        "select coalesce(sum(amount),0) from refunds where payment_id=? and status<>'FAILED'",
        BigDecimal.class,
        payment);
  }

  /** Money kept for the booking: applied payments minus their refunds. */
  public BigDecimal netPaid(long booking) {
    return db.queryForObject(
        "select coalesce(sum(p.amount),0) - coalesce((select sum(r.amount) from refunds r join payments"
            + " p2 on p2.id=r.payment_id where p2.booking_id=? and p2.status='PAID' and"
            + " p2.applied_to_booking=true and r.status<>'FAILED'),0) from payments p where"
            + " p.booking_id=? and p.status='PAID' and p.applied_to_booking=true",
        BigDecimal.class,
        booking,
        booking);
  }

  /** Opens a refund of {@code amount} (a payment may be refunded in several parts). */
  public long requestRefund(Payment payment, BigDecimal amount, String reason, Long by) {
    long n = db.queryForObject("select count(*) from refunds where payment_id=?", Long.class, payment.id());
    return InsertSupport.insert(
        db,
        "insert into refunds(payment_id,idempotency_key,amount,reason,requested_by) values(?,?,?,?,?)",
        payment.id(),
        "RF-" + payment.reference() + (n == 0 ? "" : "-" + (n + 1)),
        amount,
        reason.length() > 500 ? reason.substring(0, 500) : reason,
        by);
  }

  // ---- Staff desk ----

  public record DeskPayment(
      long id,
      long bookingId,
      String bookingCode,
      String bookingStatus,
      String customerEmail,
      String hotelName,
      String reference,
      String option,
      BigDecimal amount,
      BigDecimal receivedAmount,
      String status,
      String reviewReason,
      boolean applied,
      String transactionId,
      String refundStatus,
      Instant createdAt,
      Instant paidAt) {}

  private static final RowMapper<DeskPayment> DESK =
      (r, n) ->
          new DeskPayment(
              r.getLong("id"),
              r.getLong("booking_id"),
              r.getString("booking_code"),
              r.getString("booking_status"),
              r.getString("customer_email"),
              r.getString("hotel_name"),
              r.getString("merchant_reference"),
              r.getString("payment_option"),
              r.getBigDecimal("amount"),
              r.getBigDecimal("received_amount"),
              r.getString("status"),
              r.getString("review_reason"),
              r.getBoolean("applied_to_booking"),
              r.getString("provider_transaction_id"),
              r.getString("refund_status"),
              instant(r.getTimestamp("created_at")),
              instant(r.getTimestamp("paid_at")));

  /**
   * Payments for the desk. {@code review} true: flagged ones that still need a person (no refund
   * opened yet). {@code q} matches the payment reference, booking code or guest email exactly.
   */
  public com.example.api_booking.common.api.PageResponse<DeskPayment> desk(
      com.example.api_booking.common.api.PageQuery p,
      String status,
      boolean review,
      String q,
      Collection<Long> hotels) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (status != null) {
      where.append(" and p.status=?");
      args.add(status);
    }
    if (review)
      where.append(" and p.review_reason is not null and not exists(select 1 from refunds r where r.payment_id=p.id)");
    where.append(StaffHotelRepository.inClause("b.hotel_id", hotels, args));
    if (q != null) {
      where.append(
          " and (upper(p.merchant_reference)=upper(?) or upper(b.booking_code)=upper(?) or"
              + " lower(b.customer_email)=lower(?))");
      args.add(q);
      args.add(q);
      args.add(q);
    }
    String from =
        " from payments p join bookings b on b.id=p.booking_id left join hotels h on"
            + " h.id=b.hotel_id";
    long count = db.queryForObject("select count(*)" + from + where, Long.class, args.toArray());
    args.add(p.size());
    args.add(p.offset());
    return com.example.api_booking.common.api.PageResponse.of(
        db.query(
            "select p.*, b.booking_code, b.status booking_status, b.customer_email, h.name"
                + " hotel_name, (select r.status from refunds r where r.payment_id=p.id order by r.id desc"
                + " limit 1) refund_status"
                + from
                + where
                + " order by p."
                + p.order().replace(", id", ", p.id")
                + " limit ? offset ?",
            DESK,
            args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  public record DeskRefund(
      long id,
      long paymentId,
      long bookingId,
      String bookingCode,
      String customerEmail,
      String hotelName,
      String paymentReference,
      String transactionId,
      BigDecimal amount,
      String reason,
      String status,
      String reference,
      Instant createdAt,
      Instant refundedAt) {}

  public com.example.api_booking.common.api.PageResponse<DeskRefund> refundDesk(
      com.example.api_booking.common.api.PageQuery p, String status, Collection<Long> hotels) {
    List<Object> filterArgs = new ArrayList<>();
    String where = " where 1=1";
    if (status != null) {
      where += " and r.status=?";
      filterArgs.add(status);
    }
    where += StaffHotelRepository.inClause("b.hotel_id", hotels, filterArgs);
    Object[] filter = filterArgs.toArray();
    String from =
        " from refunds r join payments p on p.id=r.payment_id join bookings b on b.id=p.booking_id"
            + " left join hotels h on h.id=b.hotel_id";
    long count = db.queryForObject("select count(*)" + from + where, Long.class, filter);
    List<Object> args = new ArrayList<>(List.of(filter));
    args.add(p.size());
    args.add(p.offset());
    return com.example.api_booking.common.api.PageResponse.of(
        db.query(
            "select r.*, p.booking_id, b.booking_code, b.customer_email, h.name hotel_name,"
                + " p.merchant_reference, p.provider_transaction_id"
                + from
                + where
                + " order by r."
                + p.order().replace(", id", ", r.id")
                + " limit ? offset ?",
            (r, n) ->
                new DeskRefund(
                    r.getLong("id"),
                    r.getLong("payment_id"),
                    r.getLong("booking_id"),
                    r.getString("booking_code"),
                    r.getString("customer_email"),
                    r.getString("hotel_name"),
                    r.getString("merchant_reference"),
                    r.getString("provider_transaction_id"),
                    r.getBigDecimal("amount"),
                    r.getString("reason"),
                    r.getString("status"),
                    r.getString("provider_refund_id"),
                    instant(r.getTimestamp("created_at")),
                    instant(r.getTimestamp("refunded_at"))),
            args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  /** PENDING → REFUNDED with the bank reference of the transfer back; false if already done. */
  public boolean completeRefund(long id, String reference, long by) {
    return db.update(
            "update refunds set status='REFUNDED',provider_refund_id=?,completed_by=?,"
                + "refunded_at=current_timestamp,updated_at=current_timestamp where id=? and"
                + " status='PENDING'",
            reference,
            by,
            id)
        == 1;
  }

  public static BusinessException missing() {
    return new BusinessException(404, "PAYMENT_NOT_FOUND", "Không tìm thấy giao dịch thanh toán");
  }
}
