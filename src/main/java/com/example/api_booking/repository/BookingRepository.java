package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Bookings: rows, lists and guarded state changes. Business rules live in BookingService. */
@Repository
public class BookingRepository {
  private final JdbcTemplate db;

  public BookingRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record BookingRow(
      long id,
      String code,
      long customerId,
      String customerName,
      String customerEmail,
      Long hotelId,
      String hotelName,
      Long roomTypeId,
      String roomTypeName,
      int roomCount,
      LocalDate checkIn,
      LocalDate checkOut,
      int guests,
      BigDecimal pricePerNight,
      BigDecimal totalPrice,
      String currency,
      String status,
      String note,
      String cancellationPolicy,
      Instant arrivalAt,
      Instant freeCancelUntil,
      String timezone,
      Instant createdAt,
      Instant confirmedAt,
      Instant checkedInAt,
      Instant checkedOutAt,
      Instant cancelledAt,
      String cancellationReason,
      Instant holdExpiresAt,
      long roomId,
      String hotelAddress,
      String hotelPhone,
      String hotelEmail) {}

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static final RowMapper<BookingRow> MAPPER =
      (r, n) ->
          new BookingRow(
              r.getLong("id"),
              r.getString("booking_code"),
              r.getLong("customer_id"),
              r.getString("customer_name"),
              r.getString("customer_email"),
              r.getObject("hotel_id", Long.class),
              r.getString("hotel_name"),
              r.getObject("room_type_id", Long.class),
              r.getString("room_name"),
              Optional.ofNullable(r.getObject("room_count", Integer.class)).orElse(1),
              r.getObject("check_in", LocalDate.class),
              r.getObject("check_out", LocalDate.class),
              r.getInt("guests"),
              r.getBigDecimal("price_per_night"),
              r.getBigDecimal("total_price"),
              r.getString("currency"),
              r.getString("status"),
              r.getString("note"),
              r.getString("cancellation_policy_snapshot"),
              instant(r.getTimestamp("check_in_at")),
              instant(r.getTimestamp("free_cancel_until")),
              r.getString("hotel_timezone_snapshot"),
              instant(r.getTimestamp("created_at")),
              instant(r.getTimestamp("confirmed_at")),
              instant(r.getTimestamp("checked_in_at")),
              instant(r.getTimestamp("checked_out_at")),
              instant(r.getTimestamp("cancelled_at")),
              r.getString("cancellation_reason"),
              instant(r.getTimestamp("hold_expires_at")),
              r.getLong("room_id"),
              r.getString("hotel_address"),
              r.getString("hotel_phone"),
              r.getString("hotel_email"));

  private static final String SELECT =
      "select b.*, h.name hotel_name, h.address hotel_address, h.phone hotel_phone, h.contact_email"
          + " hotel_email from bookings b left join hotels h on h.id=b.hotel_id";

  public Optional<BookingRow> find(long id, boolean lock) {
    // FOR UPDATE cannot follow an outer join on PostgreSQL: lock the booking row first.
    if (lock) db.query("select id from bookings where id=? for update", (r, n) -> 0, id);
    return db.query(SELECT + " where b.id=?", MAPPER, id).stream().findFirst();
  }

  public Optional<BookingRow> byKey(long customer, String key) {
    return db.query(SELECT + " where b.customer_id=? and b.request_key=?", MAPPER, customer, key)
        .stream()
        .findFirst();
  }

  /** Filters are optional; {@code q} matches the booking code or the guest email exactly. */
  public PageResponse<BookingRow> list(
      PageQuery p, Long customer, String status, Long hotel, String q, Collection<Long> hotels) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (customer != null) {
      where.append(" and b.customer_id=?");
      args.add(customer);
    }
    if (status != null) {
      where.append(" and b.status=?");
      args.add(status);
    }
    if (hotel != null) {
      where.append(" and b.hotel_id=?");
      args.add(hotel);
    }
    where.append(StaffHotelRepository.inClause("b.hotel_id", hotels, args));
    if (q != null) {
      where.append(" and (upper(b.booking_code)=upper(?) or lower(b.customer_email)=lower(?))");
      args.add(q);
      args.add(q);
    }
    long count =
        db.queryForObject(
            "select count(*) from bookings b" + where, Long.class, args.toArray());
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(
            SELECT + where + " order by b." + p.order().replace(", id", ", b.id") + " limit ? offset ?",
            MAPPER,
            args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  public record RoomType(
      long id,
      long hotelId,
      String name,
      int capacity,
      BigDecimal basePrice,
      String policy,
      String timezone,
      LocalTime checkInTime) {}

  public Optional<RoomType> roomType(long id) {
    return db.query(
            "select t.*, h.cancellation_policy, h.timezone, h.check_in_time from room_types t join"
                + " hotels h on h.id=t.hotel_id where t.id=? and t.active=true",
            (r, n) ->
                new RoomType(
                    r.getLong("id"),
                    r.getLong("hotel_id"),
                    r.getString("name"),
                    r.getInt("capacity"),
                    r.getBigDecimal("base_price"),
                    r.getString("cancellation_policy"),
                    r.getString("timezone"),
                    r.getObject("check_in_time", LocalTime.class)),
            id)
        .stream()
        .findFirst();
  }

  /**
   * Locks every unlocked room of the type (in id order, so concurrent bookings queue instead of
   * deadlocking) and returns the ones free for every night of [start, end). Same rule as the
   * catalog's availability count.
   */
  public List<Long> lockFreeRooms(long roomType, LocalDate start, LocalDate end) {
    return lockFreeRooms(roomType, start, end, null);
  }

  /**
   * As above, ignoring the nights held by {@code exclude} (a booking changing its dates). Rooms
   * the booking already uses come first so a guest keeps their room when it is still free.
   */
  public List<Long> lockFreeRooms(long roomType, LocalDate start, LocalDate end, Long exclude) {
    List<Long> rooms =
        db.queryForList(
            "select id from rooms where room_type_id=? and locked=false order by id for update",
            Long.class,
            roomType);
    long other = exclude == null ? -1 : exclude;
    List<Long> own =
        exclude == null
            ? List.of()
            : db.queryForList("select room_id from booking_rooms where booking_id=?", Long.class, exclude);
    List<Long> free = new ArrayList<>();
    for (long room : rooms) {
      long busy =
          db.queryForObject(
              "select (select count(*) from bookings b where b.room_id=? and b.id<>? and b.status in"
                  + " ('PENDING','CONFIRMED','CHECKED_IN') and (b.hold_expires_at is null or"
                  + " b.hold_expires_at>current_timestamp) and b.check_in<? and b.check_out>?)"
                  + " + (select count(*) from room_inventory i where i.room_id=? and"
                  + " i.stay_date>=? and i.stay_date<? and i.state<>'AVAILABLE' and"
                  + " (i.hold_expires_at is null or i.hold_expires_at>current_timestamp) and"
                  + " (i.booking_room_id is null or i.booking_room_id not in (select br.id from"
                  + " booking_rooms br where br.booking_id=?)))",
              Long.class,
              room,
              other,
              end,
              start,
              room,
              start,
              end,
              other);
      if (busy == 0) free.add(room);
    }
    List<Long> ordered = new ArrayList<>(free.stream().filter(own::contains).toList());
    free.stream().filter(r -> !own.contains(r)).forEach(ordered::add);
    return ordered;
  }

  public String roomLabel(long room) {
    return db.queryForObject("select code || ' · ' || name from rooms where id=?", String.class, room);
  }

  public long create(
      long customer,
      String name,
      String email,
      RoomType type,
      long firstRoom,
      int rooms,
      LocalDate checkIn,
      LocalDate checkOut,
      int guests,
      BigDecimal total,
      String key,
      String code,
      String note,
      Instant arrival,
      Instant freeUntil,
      Instant holdUntil) {
    return InsertSupport.insert(
        db,
        "insert into bookings(room_id,customer_id,customer_name,customer_email,room_name,check_in,"
            + "check_out,guests,price_per_night,total_price,request_key,booking_code,hotel_id,"
            + "room_type_id,room_count,note,cancellation_policy_snapshot,check_in_at,"
            + "free_cancel_until,hotel_timezone_snapshot,hold_expires_at)"
            + " values(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        firstRoom,
        customer,
        name,
        email,
        type.name(),
        checkIn,
        checkOut,
        guests,
        type.basePrice(),
        total,
        key,
        code,
        type.hotelId(),
        type.id(),
        rooms,
        note,
        type.policy(),
        Timestamp.from(arrival),
        Timestamp.from(freeUntil),
        type.timezone(),
        holdUntil == null ? null : Timestamp.from(holdUntil));
  }

  /**
   * PENDING → CONFIRMED and the hold no longer expires; false when another request changed the
   * booking first. {@code actor} is null when a verified payment confirms it.
   */
  public boolean confirm(long id, Long actor) {
    return db.update(
            "update bookings set status='CONFIRMED',confirmed_by=?,confirmed_at=current_timestamp,"
                + "hold_expires_at=null where id=? and status='PENDING'",
            actor,
            id)
        == 1;
  }

  /** PENDING bookings whose payment hold has run out, oldest first. */
  public List<Long> overdue(int limit) {
    return db.queryForList(
        "select id from bookings where status='PENDING' and hold_expires_at is not null and"
            + " hold_expires_at<=current_timestamp order by hold_expires_at limit ?",
        Long.class,
        limit);
  }

  /** New stay dates and price; the caller has re-reserved the nights. */
  public boolean changeDates(
      long id,
      LocalDate checkIn,
      LocalDate checkOut,
      long firstRoom,
      BigDecimal pricePerNight,
      BigDecimal total,
      Instant arrival,
      Instant freeUntil,
      Collection<String> from) {
    List<Object> args =
        new ArrayList<>(
            List.of(checkIn, checkOut, firstRoom, pricePerNight, total, Timestamp.from(arrival), Timestamp.from(freeUntil), id));
    args.addAll(from);
    return db.update(
            "update bookings set check_in=?,check_out=?,room_id=?,price_per_night=?,total_price=?,"
                + "check_in_at=?,free_cancel_until=? where id=? and status in ("
                + String.join(",", Collections.nCopies(from.size(), "?"))
                + ")",
            args.toArray())
        == 1;
  }

  /** PENDING → EXPIRED once the hold has run out. */
  public boolean expire(long id) {
    return db.update(
            "update bookings set status='EXPIRED' where id=? and status='PENDING' and"
                + " hold_expires_at is not null and hold_expires_at<=current_timestamp",
            id)
        == 1;
  }

  /** CONFIRMED → CHECKED_IN. */
  public boolean checkIn(long id, long actor) {
    return db.update(
            "update bookings set status='CHECKED_IN',checked_in_at=current_timestamp,checked_in_by=?"
                + " where id=? and status='CONFIRMED'",
            actor,
            id)
        == 1;
  }

  /** CHECKED_IN → COMPLETED (guest has checked out). */
  public boolean checkOut(long id, long actor) {
    return db.update(
            "update bookings set status='COMPLETED',checked_out_at=current_timestamp,checked_out_by=?"
                + " where id=? and status='CHECKED_IN'",
            actor,
            id)
        == 1;
  }

  public boolean cancel(long id, long actor, String reason, Collection<String> from) {
    List<Object> args = new ArrayList<>(List.of(actor, reason, id));
    args.addAll(from);
    return db.update(
            "update bookings set status='CANCELLED',cancelled_at=current_timestamp,cancelled_by=?,"
                + "cancellation_reason=?,hold_expires_at=null where id=? and status in ("
                + String.join(",", Collections.nCopies(from.size(), "?"))
                + ")",
            args.toArray())
        == 1;
  }

  public boolean overlaps(long room, LocalDate start, LocalDate end, long exclude) {
    return db.queryForObject(
            "select count(*) from bookings b where (room_id=? or exists(select 1 from booking_rooms"
                + " br where br.booking_id=b.id and br.room_id=?)) and id<>? and status in"
                + " ('PENDING','CONFIRMED','CHECKED_IN') and check_in<? and check_out>?",
            Long.class,
            room,
            room,
            exclude,
            end,
            start)
        > 0;
  }

  public boolean active(long room, LocalDate today) {
    return db.queryForObject(
            "select count(*) from bookings b where (room_id=? or exists(select 1 from booking_rooms"
                + " br where br.booking_id=b.id and br.room_id=?)) and status in"
                + " ('PENDING','CONFIRMED','CHECKED_IN') and check_out>?",
            Long.class,
            room,
            room,
            today)
        > 0;
  }

  public boolean booked(long room, LocalDate today) {
    return db.queryForObject(
            "select count(*) from bookings b where (room_id=? or exists(select 1 from booking_rooms"
                + " br where br.booking_id=b.id and br.room_id=?)) and status in"
                + " ('CONFIRMED','CHECKED_IN') and check_out>?",
            Long.class,
            room,
            room,
            today)
        > 0;
  }
}
