package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import com.example.api_booking.dto.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * Catalog administration: hotels, room types and physical rooms. Every update is conditional on
 * the version the admin last saw; rules live in CatalogAdminService.
 */
@Repository
public class CatalogAdminRepository {
  private final JdbcTemplate db;

  public CatalogAdminRepository(JdbcTemplate db) {
    this.db = db;
  }

  /** Escapes a search text for LIKE ... ESCAPE '!'. */
  static String like(String q) {
    return "%" + q.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
  }

  // ---- Hotels ----

  public record Hotel(
      long id,
      String name,
      String address,
      String city,
      String contactEmail,
      String phone,
      BigDecimal latitude,
      BigDecimal longitude,
      String timezone,
      LocalTime checkInTime,
      LocalTime checkOutTime,
      String cancellationPolicy,
      long roomTypes,
      long rooms,
      long version) {}

  private static final RowMapper<Hotel> HOTEL =
      (r, n) ->
          new Hotel(
              r.getLong("id"),
              r.getString("name"),
              r.getString("address"),
              r.getString("city"),
              r.getString("contact_email"),
              r.getString("phone"),
              r.getBigDecimal("latitude"),
              r.getBigDecimal("longitude"),
              r.getString("timezone"),
              r.getObject("check_in_time", LocalTime.class),
              r.getObject("check_out_time", LocalTime.class),
              r.getString("cancellation_policy"),
              r.getLong("room_type_count"),
              r.getLong("room_count"),
              r.getLong("version"));

  private static final String HOTELS =
      "select h.*, (select count(*) from room_types t where t.hotel_id=h.id) room_type_count,"
          + " (select count(*) from rooms r join room_types t on t.id=r.room_type_id where"
          + " t.hotel_id=h.id) room_count from hotels h";

  public Optional<Hotel> hotel(long id) {
    return db.query(HOTELS + " where h.id=?", HOTEL, id).stream().findFirst();
  }

  public PageResponse<Hotel> hotels(PageQuery p, String q) {
    String where = q == null ? "" : " where lower(h.name) like lower(?) escape '!' or lower(coalesce(h.city,'')) like lower(?) escape '!'";
    Object[] filter = q == null ? new Object[0] : new Object[] {like(q), like(q)};
    long count = db.queryForObject("select count(*) from hotels h" + where, Long.class, filter);
    List<Object> args = new ArrayList<>(List.of(filter));
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(HOTELS + where + " order by h." + p.order().replace(", id", ", h.id") + " limit ? offset ?", HOTEL, args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  public long createHotel(HotelRequest r) {
    return InsertSupport.insert(
        db,
        "insert into hotels(name,address,city,contact_email,phone,latitude,longitude,timezone,"
            + "check_in_time,check_out_time,cancellation_policy) values(?,?,?,?,?,?,?,?,?,?,?)",
        r.name().strip(),
        r.address().strip(),
        blank(r.city()),
        r.contactEmail().strip(),
        r.phone().strip(),
        r.latitude(),
        r.longitude(),
        r.timezone().strip(),
        r.checkInTime(),
        r.checkOutTime(),
        r.cancellationPolicy());
  }

  /** False when someone else changed the hotel since {@code version}. */
  public boolean updateHotel(long id, long version, HotelRequest r) {
    return db.update(
            "update hotels set name=?,address=?,city=?,contact_email=?,phone=?,latitude=?,"
                + "longitude=?,timezone=?,check_in_time=?,check_out_time=?,cancellation_policy=?,"
                + "version=version+1,updated_at=current_timestamp where id=? and version=?",
            r.name().strip(),
            r.address().strip(),
            blank(r.city()),
            r.contactEmail().strip(),
            r.phone().strip(),
            r.latitude(),
            r.longitude(),
            r.timezone().strip(),
            r.checkInTime(),
            r.checkOutTime(),
            r.cancellationPolicy(),
            id,
            version)
        == 1;
  }

  // ---- Room types ----

  public record RoomType(
      long id,
      long hotelId,
      String hotelName,
      String name,
      String description,
      int capacity,
      BigDecimal basePrice,
      boolean active,
      long rooms,
      long version) {}

  private static final RowMapper<RoomType> TYPE =
      (r, n) ->
          new RoomType(
              r.getLong("id"),
              r.getLong("hotel_id"),
              r.getString("hotel_name"),
              r.getString("name"),
              r.getString("description"),
              r.getInt("capacity"),
              r.getBigDecimal("base_price"),
              r.getBoolean("active"),
              r.getLong("room_count"),
              r.getLong("version"));

  private static final String TYPES =
      "select t.*, h.name hotel_name, (select count(*) from rooms r where r.room_type_id=t.id)"
          + " room_count from room_types t join hotels h on h.id=t.hotel_id";

  public Optional<RoomType> roomType(long id) {
    return db.query(TYPES + " where t.id=?", TYPE, id).stream().findFirst();
  }

  public PageResponse<RoomType> roomTypes(PageQuery p, Long hotel, Boolean active) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (hotel != null) {
      where.append(" and t.hotel_id=?");
      args.add(hotel);
    }
    if (active != null) {
      where.append(" and t.active=?");
      args.add(active);
    }
    long count =
        db.queryForObject("select count(*) from room_types t" + where, Long.class, args.toArray());
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(TYPES + where + " order by t." + p.order().replace(", id", ", t.id") + " limit ? offset ?", TYPE, args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  public long createRoomType(RoomTypeRequest r) {
    return InsertSupport.insert(
        db,
        "insert into room_types(hotel_id,name,description,capacity,base_price,active)"
            + " values(?,?,?,?,?,?)",
        r.hotelId(),
        r.name().strip(),
        blank(r.description()),
        r.capacity(),
        r.basePrice(),
        r.active());
  }

  /** The hotel of a room type never changes; bookings and prices are tied to it. */
  public boolean updateRoomType(long id, long version, RoomTypeRequest r) {
    return db.update(
            "update room_types set name=?,description=?,capacity=?,base_price=?,active=?,"
                + "version=version+1,updated_at=current_timestamp where id=? and version=?",
            r.name().strip(),
            blank(r.description()),
            r.capacity(),
            r.basePrice(),
            r.active(),
            id,
            version)
        == 1;
  }

  // ---- Physical rooms ----

  public record AdminRoom(
      long id,
      String code,
      String name,
      Long roomTypeId,
      String roomTypeName,
      Long hotelId,
      String hotelName,
      Integer floorNumber,
      boolean locked,
      long upcomingBookings,
      long version) {}

  private static final RowMapper<AdminRoom> ROOM =
      (r, n) ->
          new AdminRoom(
              r.getLong("id"),
              r.getString("code"),
              r.getString("name"),
              r.getObject("room_type_id", Long.class),
              r.getString("room_type_name"),
              r.getObject("hotel_id", Long.class),
              r.getString("hotel_name"),
              r.getObject("floor_number", Integer.class),
              r.getBoolean("locked"),
              r.getLong("upcoming"),
              r.getLong("version"));

  /** Bookings that still occupy the room from {@code today} on. */
  private static final String UPCOMING =
      "(select count(distinct b.id) from bookings b left join booking_rooms br on"
          + " br.booking_id=b.id where (b.room_id=r.id or br.room_id=r.id) and b.status in"
          + " ('PENDING','CONFIRMED','CHECKED_IN') and b.check_out>?)";

  private static final String ROOMS =
      "select r.id, r.code, r.name, r.room_type_id, r.floor_number, r.locked, r.version,"
          + " t.name room_type_name, h.id hotel_id, h.name hotel_name, "
          + UPCOMING
          + " upcoming from rooms r left join room_types t on t.id=r.room_type_id left join hotels"
          + " h on h.id=t.hotel_id";

  public Optional<AdminRoom> room(long id, LocalDate today) {
    return db.query(ROOMS + " where r.id=?", ROOM, today, id).stream().findFirst();
  }

  public PageResponse<AdminRoom> rooms(
      PageQuery p, Long hotel, Long roomType, String q, LocalDate today) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> filter = new ArrayList<>();
    if (hotel != null) {
      where.append(" and t.hotel_id=?");
      filter.add(hotel);
    }
    if (roomType != null) {
      where.append(" and r.room_type_id=?");
      filter.add(roomType);
    }
    if (q != null) {
      where.append(" and (lower(r.code) like lower(?) escape '!' or lower(r.name) like lower(?) escape '!')");
      filter.add(like(q));
      filter.add(like(q));
    }
    long count =
        db.queryForObject(
            "select count(*) from rooms r left join room_types t on t.id=r.room_type_id" + where,
            Long.class,
            filter.toArray());
    List<Object> args = new ArrayList<>();
    args.add(today);
    args.addAll(filter);
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(ROOMS + where + " order by r." + p.order().replace(", id", ", r.id") + " limit ? offset ?", ROOM, args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  /** Legacy columns (type, price, capacity) are copied from the room type the room belongs to. */
  public long createRoom(RoomAdminRequest r, RoomType type) {
    return InsertSupport.insert(
        db,
        "insert into rooms(code,name,type,price,capacity,room_type_id,floor_number)"
            + " values(?,?,?,?,?,?,?)",
        r.code().strip(),
        r.name().strip(),
        type.name(),
        type.basePrice(),
        type.capacity(),
        type.id(),
        r.floorNumber());
  }

  public boolean updateRoom(long id, long version, RoomAdminRequest r, RoomType type) {
    return db.update(
            "update rooms set code=?,name=?,type=?,price=?,capacity=?,room_type_id=?,"
                + "floor_number=?,version=version+1 where id=? and version=?",
            r.code().strip(),
            r.name().strip(),
            type.name(),
            type.basePrice(),
            type.capacity(),
            type.id(),
            r.floorNumber(),
            id,
            version)
        == 1;
  }

  public boolean lockRoom(long id, boolean locked) {
    return db.update(
            "update rooms set locked=?,version=version+1 where id=? and locked<>?", locked, id, locked)
        == 1;
  }

  /** Row lock on the physical room, the same lock bookings take before choosing rooms. */
  public void lockRoomRow(long id) {
    db.query("select id from rooms where id=? for update", (rs, n) -> 0, id);
  }

  private static String blank(String value) {
    return value == null || value.isBlank() ? null : value.strip();
  }
}
