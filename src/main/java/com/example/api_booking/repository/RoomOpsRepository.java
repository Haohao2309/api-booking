package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Physical rooms during a stay: room lines, moving a guest, housekeeping. Rules live in services. */
@Repository
public class RoomOpsRepository {
  private final JdbcTemplate db;

  public RoomOpsRepository(JdbcTemplate db) {
    this.db = db;
  }

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  // ---- Room lines of a booking ----

  public record Line(
      long lineId,
      long roomId,
      String roomCode,
      String label,
      BigDecimal pricePerNight,
      int nights,
      BigDecimal subtotal,
      Long roomTypeId,
      String housekeeping) {}

  private static final RowMapper<Line> LINE =
      (r, n) ->
          new Line(
              r.getLong("id"),
              r.getLong("room_id"),
              r.getString("code"),
              r.getString("room_label_snapshot"),
              r.getBigDecimal("price_per_night"),
              r.getInt("number_of_nights"),
              r.getBigDecimal("subtotal"),
              r.getObject("room_type_id", Long.class),
              r.getString("housekeeping_status"));

  private static final String LINES =
      "select br.*, ro.code, ro.room_type_id, ro.housekeeping_status from booking_rooms br join rooms"
          + " ro on ro.id=br.room_id";

  public List<Line> lines(long booking) {
    return db.query(LINES + " where br.booking_id=? order by br.id", LINE, booking);
  }

  public Optional<Line> line(long booking, long room) {
    return db.query(LINES + " where br.booking_id=? and br.room_id=?", LINE, booking, room).stream().findFirst();
  }

  /** Codes of the rooms this booking sleeps in on {@code night} that are not CLEAN. */
  public List<String> notReady(long booking, LocalDate night) {
    return db.queryForList(
        "select ro.code from booking_rooms br join rooms ro on ro.id=br.room_id join room_inventory i"
            + " on i.booking_room_id=br.id and i.stay_date=? where br.booking_id=? and"
            + " ro.housekeeping_status<>'CLEAN' order by ro.code",
        String.class,
        night,
        booking);
  }

  public void markDirty(long booking) {
    db.update(
        "update rooms set housekeeping_status='DIRTY',housekeeping_updated_at=current_timestamp where id"
            + " in (select room_id from booking_rooms where booking_id=?)",
        booking);
  }

  public void markRoomDirty(long room) {
    db.update(
        "update rooms set housekeeping_status='DIRTY',housekeeping_updated_at=current_timestamp where id=?",
        room);
  }

  /** Same rule as booking and the catalog: no other active booking or unexpired hold. */
  private static final String FREE =
      " not ro.locked and not exists(select 1 from bookings b where b.room_id=ro.id and b.id<>? and"
          + " b.status in ('PENDING','CONFIRMED','CHECKED_IN') and (b.hold_expires_at is null or"
          + " b.hold_expires_at>current_timestamp) and b.check_in<? and b.check_out>?) and not"
          + " exists(select 1 from room_inventory i where i.room_id=ro.id and i.stay_date>=? and"
          + " i.stay_date<? and i.state<>'AVAILABLE' and (i.hold_expires_at is null or"
          + " i.hold_expires_at>current_timestamp))";

  public record Candidate(long id, String code, String name, Integer floorNumber, String housekeeping) {}

  /** Rooms of the type free for [from, to), excluding the rooms already in the booking. */
  public List<Candidate> candidates(long roomType, long booking, LocalDate from, LocalDate to) {
    return db.query(
        "select ro.id, ro.code, ro.name, ro.floor_number, ro.housekeeping_status from rooms ro where"
            + " ro.room_type_id=? and not exists(select 1 from booking_rooms br where br.booking_id=?"
            + " and br.room_id=ro.id) and"
            + FREE
            + " order by case ro.housekeeping_status when 'CLEAN' then 0 else 1 end, ro.code",
        (r, n) ->
            new Candidate(
                r.getLong("id"),
                r.getString("code"),
                r.getString("name"),
                r.getObject("floor_number", Integer.class),
                r.getString("housekeeping_status")),
        roomType,
        booking,
        booking,
        to,
        from,
        from,
        to);
  }

  /** Free rooms of the type for [from, to), counting the booking's own nights as free. */
  public int freeCount(long roomType, long booking, LocalDate from, LocalDate to) {
    return db.queryForObject(
        "select count(*) from rooms ro where ro.room_type_id=? and not ro.locked and not exists(select 1"
            + " from bookings b where b.room_id=ro.id and b.id<>? and b.status in"
            + " ('PENDING','CONFIRMED','CHECKED_IN') and (b.hold_expires_at is null or"
            + " b.hold_expires_at>current_timestamp) and b.check_in<? and b.check_out>?) and not"
            + " exists(select 1 from room_inventory i where i.room_id=ro.id and i.stay_date>=? and"
            + " i.stay_date<? and i.state<>'AVAILABLE' and (i.hold_expires_at is null or"
            + " i.hold_expires_at>current_timestamp) and (i.booking_room_id is null or"
            + " i.booking_room_id not in (select br.id from booking_rooms br where br.booking_id=?)))",
        Integer.class,
        roomType,
        booking,
        to,
        from,
        from,
        to,
        booking);
  }

  public boolean free(long room, long booking, LocalDate from, LocalDate to) {
    return db.queryForObject(
            "select count(*) from rooms ro where ro.id=? and" + FREE,
            Long.class,
            room,
            booking,
            to,
            from,
            from,
            to)
        == 1;
  }

  /** Row locks in id order, the order bookings use, so concurrent changes queue. */
  public void lockRooms(long... ids) {
    long[] sorted = ids.clone();
    Arrays.sort(sorted);
    for (long id : sorted) db.query("select id from rooms where id=? for update", (r, n) -> 0, id);
  }

  public Optional<Long> roomType(long room) {
    return db.queryForList("select room_type_id from rooms where id=?", Long.class, room).stream()
        .filter(Objects::nonNull)
        .findFirst();
  }

  /** Frees the line's nights from {@code from} on. */
  public void releaseLineFrom(long line, LocalDate from) {
    db.update(
        "update room_inventory set state='AVAILABLE',booking_room_id=null,hold_expires_at=null,"
            + "version=version+1,updated_at=current_timestamp where booking_room_id=? and stay_date>=?",
        line,
        from);
  }

  public void deleteLine(long line) {
    db.update("delete from booking_rooms where id=?", line);
  }

  public void shortenLine(long line, int nights, BigDecimal subtotal) {
    db.update(
        "update booking_rooms set number_of_nights=?,subtotal=? where id=?", nights, subtotal, line);
  }

  public void legacyRoom(long booking, long from, long to) {
    db.update("update bookings set room_id=? where id=? and room_id=?", to, booking, from);
  }

  // ---- Housekeeping board ----

  public record BoardRoom(
      long id,
      String code,
      String name,
      Integer floorNumber,
      String roomTypeName,
      long hotelId,
      String hotelName,
      boolean locked,
      String status,
      String note,
      Instant updatedAt,
      String occupiedBy,
      String arrivingBooking,
      String departingBooking) {}

  public PageResponse<BoardRoom> board(
      PageQuery p, Collection<Long> hotels, Long hotel, String status, String q, LocalDate today) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> filter = new ArrayList<>();
    where.append(StaffHotelRepository.inClause("t.hotel_id", hotels, filter));
    if (hotel != null) {
      where.append(" and t.hotel_id=?");
      filter.add(hotel);
    }
    if (status != null) {
      where.append(" and ro.housekeeping_status=?");
      filter.add(status);
    }
    if (q != null) {
      where.append(" and lower(ro.code) like lower(?) escape '!'");
      filter.add(CatalogAdminRepository.like(q));
    }
    String from = " from rooms ro join room_types t on t.id=ro.room_type_id join hotels h on h.id=t.hotel_id";
    long count = db.queryForObject("select count(*)" + from + where, Long.class, filter.toArray());
    List<Object> args = new ArrayList<>(List.of(today, today, today));
    args.addAll(filter);
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(
            "select ro.id, ro.code, ro.name, ro.floor_number, ro.locked, ro.housekeeping_status,"
                + " ro.housekeeping_note, ro.housekeeping_updated_at, t.name type_name, h.id hotel_id,"
                + " h.name hotel_name,"
                + " (select min(b.booking_code) from room_inventory i join booking_rooms br on"
                + " br.id=i.booking_room_id join bookings b on b.id=br.booking_id where i.room_id=ro.id"
                + " and i.stay_date=? and b.status='CHECKED_IN') occupied_by,"
                + " (select min(b.booking_code) from room_inventory i join booking_rooms br on"
                + " br.id=i.booking_room_id join bookings b on b.id=br.booking_id where i.room_id=ro.id"
                + " and i.stay_date=? and b.check_in=i.stay_date and b.status='CONFIRMED') arriving,"
                + " (select min(b.booking_code) from booking_rooms br join bookings b on"
                + " b.id=br.booking_id where br.room_id=ro.id and b.status='CHECKED_IN' and"
                + " b.check_out=?) departing"
                + from
                + where
                + " order by h.name, ro.code limit ? offset ?",
            (r, n) ->
                new BoardRoom(
                    r.getLong("id"),
                    r.getString("code"),
                    r.getString("name"),
                    r.getObject("floor_number", Integer.class),
                    r.getString("type_name"),
                    r.getLong("hotel_id"),
                    r.getString("hotel_name"),
                    r.getBoolean("locked"),
                    r.getString("housekeeping_status"),
                    r.getString("housekeeping_note"),
                    instant(r.getTimestamp("housekeeping_updated_at")),
                    r.getString("occupied_by"),
                    r.getString("arriving"),
                    r.getString("departing")),
            args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  public Optional<Long> hotelOfRoom(long room) {
    return db.queryForList(
            "select t.hotel_id from rooms ro join room_types t on t.id=ro.room_type_id where ro.id=?",
            Long.class,
            room)
        .stream()
        .findFirst();
  }

  public boolean setHousekeeping(long room, String status, String note) {
    return db.update(
            "update rooms set housekeeping_status=?,housekeeping_note=?,"
                + "housekeeping_updated_at=current_timestamp where id=?",
            status,
            note,
            room)
        == 1;
  }
}
