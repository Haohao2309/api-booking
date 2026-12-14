package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import java.sql.Timestamp;
import java.time.Instant;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** In-app notifications: the customer's outbox messages (sent by email or not) with read state. */
@Repository
public class InboxRepository {
  private final JdbcTemplate db;

  public InboxRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record Item(
      long id, long bookingId, String bookingCode, String type, String subject, String body,
      Instant createdAt, Instant readAt) {}

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static final String FROM =
      " from notifications n join bookings b on b.id=n.booking_id left join email_templates t on"
          + " t.id=n.template_id where b.customer_id=?";

  public PageResponse<Item> list(PageQuery p, long customer, boolean unreadOnly) {
    String where = FROM + (unreadOnly ? " and n.read_at is null" : "");
    long count = db.queryForObject("select count(*)" + where, Long.class, customer);
    return PageResponse.of(
        db.query(
            "select n.id, n.booking_id, b.booking_code, t.template_code, n.subject, n.body, n.created_at,"
                + " n.read_at"
                + where
                + " order by n.id desc limit ? offset ?",
            (r, i) ->
                new Item(
                    r.getLong("id"), r.getLong("booking_id"), r.getString("booking_code"),
                    r.getString("template_code"), r.getString("subject"), r.getString("body"),
                    instant(r.getTimestamp("created_at")), instant(r.getTimestamp("read_at"))),
            customer,
            p.size(),
            p.offset()),
        p.page(),
        p.size(),
        count);
  }

  public long unread(long customer) {
    return db.queryForObject("select count(*)" + FROM + " and n.read_at is null", Long.class, customer);
  }

  /** False when the notification is not the customer's (or does not exist). */
  public boolean markRead(long id, long customer) {
    return db.update(
            "update notifications set read_at=coalesce(read_at,current_timestamp) where id=? and"
                + " booking_id in (select id from bookings where customer_id=?)",
            id,
            customer)
        == 1;
  }

  public int markAllRead(long customer) {
    return db.update(
        "update notifications set read_at=current_timestamp where read_at is null and booking_id in"
            + " (select id from bookings where customer_id=?)",
        customer);
  }
}
