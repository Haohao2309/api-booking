package com.example.api_booking.repository;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Public, read-only view of the hotels on sale and their room types, with whole-stay availability. */
@Repository
public class HotelCatalogRepository {
  private final JdbcTemplate db;

  public HotelCatalogRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record HotelInfo(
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
      long roomTypeCount,
      BigDecimal minPrice,
      String coverImage) {}

  public record HotelRow(
      long id,
      String name,
      String address,
      String city,
      LocalTime checkInTime,
      LocalTime checkOutTime,
      long roomTypeCount,
      long matchingRoomTypes,
      BigDecimal minPrice,
      String coverImage) {}

  public record TypeRow(
      long id,
      long hotelId,
      String hotelName,
      String name,
      String description,
      int capacity,
      BigDecimal basePrice,
      long totalRooms,
      long availableRooms,
      String coverImage) {}

  public record Amenity(long id, String name, String icon) {}

  public record Destination(String city, long hotelCount, BigDecimal minPrice) {}

  /**
   * A room is sellable for the stay when it is not locked and no live booking or inventory hold
   * covers any night of [start, end). Same rule as the room search and the booking path.
   */
  private static final String SELLABLE =
      " r.room_type_id=t.id and not r.locked"
          + " and not exists(select 1 from bookings b where b.room_id=r.id and b.status in"
          + " ('PENDING','CONFIRMED','CHECKED_IN') and (b.hold_expires_at is null or"
          + " b.hold_expires_at>current_timestamp) and b.check_in<? and b.check_out>?)"
          + " and not exists(select 1 from room_inventory i where i.room_id=r.id and"
          + " i.stay_date>=? and i.stay_date<? and i.state<>'AVAILABLE' and (i.hold_expires_at"
          + " is null or i.hold_expires_at>current_timestamp))";

  private static final String TYPE_COVER =
      "(select ri.url from room_images ri join rooms r on r.id=ri.room_id where"
          + " r.room_type_id=t.id and not r.locked order by r.id, ri.position limit 1)";

  /** First photo of the cheapest active room type that has one. */
  private static final String HOTEL_COVER =
      "(select ri.url from room_images ri join rooms r on r.id=ri.room_id join room_types t2 on"
          + " t2.id=r.room_type_id where t2.hotel_id=h.id and t2.active=true and not r.locked"
          + " order by t2.base_price, r.id, ri.position limit 1)";

  private static final String TYPE_COUNT =
      "(select count(*) from room_types t3 where t3.hotel_id=h.id and t3.active=true)";

  private static final String MIN_PRICE =
      "(select min(t4.base_price) from room_types t4 where t4.hotel_id=h.id and t4.active=true)";

  private static final RowMapper<TypeRow> TYPE =
      (r, n) ->
          new TypeRow(
              r.getLong("id"),
              r.getLong("hotel_id"),
              r.getString("hotel_name"),
              r.getString("name"),
              r.getString("description"),
              r.getInt("capacity"),
              r.getBigDecimal("base_price"),
              r.getLong("total_rooms"),
              r.getLong("available_rooms"),
              r.getString("cover_image"));

  /** Active room types (all hotels) with room counts; the stay dates may be null. */
  private String typesSelect(LocalDate start, LocalDate end, List<Object> args) {
    String available;
    if (start == null) {
      available = "(select count(*) from rooms r where r.room_type_id=t.id and not r.locked)";
    } else {
      available = "(select count(*) from rooms r where" + SELLABLE + ")";
      args.add(end);
      args.add(start);
      args.add(start);
      args.add(end);
    }
    return "select t.id, t.hotel_id, h.name as hotel_name, t.name, t.description, t.capacity,"
        + " t.base_price,"
        + " (select count(*) from rooms r where r.room_type_id=t.id and not r.locked) as total_rooms, "
        + available
        + " as available_rooms, "
        + TYPE_COVER
        + " as cover_image from room_types t join hotels h on h.id=t.hotel_id where t.active=true";
  }

  /** Conditions on the derived table x for room types able to host the stay. */
  private static String fits(
      List<Object> args, Integer guests, int rooms, BigDecimal minPrice, BigDecimal maxPrice) {
    String where = " x.available_rooms>=?";
    args.add(rooms);
    if (guests != null) {
      where += " and x.capacity*?>=?";
      args.add(rooms);
      args.add(guests);
    }
    if (minPrice != null) {
      where += " and x.base_price>=?";
      args.add(minPrice);
    }
    if (maxPrice != null) {
      where += " and x.base_price<=?";
      args.add(maxPrice);
    }
    return where;
  }

  /** Lower-cased LIKE pattern with wildcard characters escaped. */
  private static String like(String text) {
    return "%"
        + text.trim()
            .toLowerCase(Locale.ROOT)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        + "%";
  }

  /**
   * Hotels with at least one room type able to host the stay. The destination matches the city,
   * name or address. {@code minPrice} is the cheapest matching room type of each hotel.
   */
  public PageResponse<HotelRow> searchHotels(
      PageQuery page,
      String destination,
      LocalDate start,
      LocalDate end,
      Integer guests,
      int rooms,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    List<Object> args = new ArrayList<>();
    String inner = typesSelect(start, end, args);
    String where = fits(args, guests, rooms, minPrice, maxPrice);
    if (destination != null && !destination.isBlank()) {
      where +=
          " and (lower(coalesce(h.city,'')) like ? escape '\\' or lower(h.name) like ? escape '\\'"
              + " or lower(h.address) like ? escape '\\')";
      String p = like(destination);
      args.add(p);
      args.add(p);
      args.add(p);
    }
    String grouped =
        "select h.id, h.name, h.address, h.city, h.check_in_time, h.check_out_time,"
            + " count(x.id) as matching_types, min(x.base_price) as min_price"
            + " from hotels h join ("
            + inner
            + ") x on x.hotel_id=h.id where"
            + where
            + " group by h.id, h.name, h.address, h.city, h.check_in_time, h.check_out_time";
    long total =
        db.queryForObject("select count(*) from (" + grouped + ") z", Long.class, args.toArray());
    args.add(page.size());
    args.add(page.offset());
    // Allow-listed sort names (id, name, price) map to columns of the derived table g.
    StringBuilder order = new StringBuilder();
    for (String part : page.order().split(", ")) {
      String[] colDir = part.split(" ");
      String col = colDir[0].equals("price") ? "min_price" : colDir[0];
      if (order.length() > 0) order.append(", ");
      order.append("g.").append(col).append(' ').append(colDir[1]);
    }
    var items =
        db.query(
            "select g.*, "
                + TYPE_COUNT.replace("h.id", "g.id")
                + " as type_count, "
                + HOTEL_COVER.replace("h.id", "g.id")
                + " as cover_image from ("
                + grouped
                + ") g order by "
                + order
                + " limit ? offset ?",
            (r, n) ->
                new HotelRow(
                    r.getLong("id"),
                    r.getString("name"),
                    r.getString("address"),
                    r.getString("city"),
                    r.getObject("check_in_time", LocalTime.class),
                    r.getObject("check_out_time", LocalTime.class),
                    r.getLong("type_count"),
                    r.getLong("matching_types"),
                    r.getBigDecimal("min_price"),
                    r.getString("cover_image")),
            args.toArray());
    return PageResponse.of(items, page.page(), page.size(), total);
  }

  public Optional<HotelInfo> hotel(long id) {
    return db
        .query(
            "select h.*, "
                + TYPE_COUNT
                + " as type_count, "
                + MIN_PRICE
                + " as min_price, "
                + HOTEL_COVER
                + " as cover_image from hotels h where h.id=?",
            (r, n) ->
                new HotelInfo(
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
                    r.getLong("type_count"),
                    r.getBigDecimal("min_price"),
                    r.getString("cover_image")),
            id)
        .stream()
        .findFirst();
  }

  public boolean hotelExists(long id) {
    return Boolean.TRUE.equals(
        db.queryForObject("select count(*)>0 from hotels where id=?", Boolean.class, id));
  }

  /**
   * Room types of one hotel able to host the stay: at least {@code rooms} sellable rooms and enough
   * combined capacity for {@code guests}. Filtering and counting happen before paging.
   */
  public PageResponse<TypeRow> searchTypes(
      long hotelId,
      PageQuery page,
      LocalDate start,
      LocalDate end,
      Integer guests,
      int rooms,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    List<Object> args = new ArrayList<>();
    String inner = typesSelect(start, end, args) + " and t.hotel_id=?";
    args.add(hotelId);
    String from = " from (" + inner + ") x where" + fits(args, guests, rooms, minPrice, maxPrice);
    long total = db.queryForObject("select count(*)" + from, Long.class, args.toArray());
    args.add(page.size());
    args.add(page.offset());
    var items =
        db.query(
            "select x.*"
                + from
                + " order by "
                // Only the derived table x is in scope, so allow-listed column names are unambiguous.
                + page.order().replace("price", "base_price")
                + " limit ? offset ?",
            TYPE,
            args.toArray());
    return PageResponse.of(items, page.page(), page.size(), total);
  }

  /** One active room type, with room counts for the stay when dates are given. */
  public Optional<TypeRow> type(long id, LocalDate start, LocalDate end) {
    List<Object> args = new ArrayList<>();
    String inner = typesSelect(start, end, args);
    args.add(id);
    return db.query(inner + " and t.id=?", TYPE, args.toArray()).stream().findFirst();
  }

  /** Cities with at least one hotel selling an active room type, most hotels first. */
  public PageResponse<Destination> destinations(PageQuery page) {
    String grouped =
        "select h.city, count(distinct h.id) as hotel_count, min(t.base_price) as min_price"
            + " from hotels h join room_types t on t.hotel_id=h.id and t.active=true"
            + " where h.city is not null and h.city<>'' group by h.city";
    long total = db.queryForObject("select count(*) from (" + grouped + ") z", Long.class);
    var items =
        db.query(
            "select * from ("
                + grouped
                + ") d order by d.hotel_count desc, d.city asc limit ? offset ?",
            (r, n) ->
                new Destination(
                    r.getString("city"), r.getLong("hotel_count"), r.getBigDecimal("min_price")),
            page.size(),
            page.offset());
    return PageResponse.of(items, page.page(), page.size(), total);
  }

  public List<Amenity> amenities(long typeId) {
    return db.query(
        "select a.id, a.name, a.icon from amenities a join room_type_amenities l on"
            + " l.amenity_id=a.id where l.room_type_id=? and a.active=true order by a.id",
        (r, n) -> new Amenity(r.getLong("id"), r.getString("name"), r.getString("icon")),
        typeId);
  }

  /** Distinct active amenities offered by the hotel's active room types. */
  public List<Amenity> hotelAmenities(long hotelId) {
    return db.query(
        "select distinct a.id, a.name, a.icon from amenities a join room_type_amenities l on"
            + " l.amenity_id=a.id join room_types t on t.id=l.room_type_id where t.hotel_id=? and"
            + " t.active=true and a.active=true order by a.id",
        (r, n) -> new Amenity(r.getLong("id"), r.getString("name"), r.getString("icon")),
        hotelId);
  }

  /** Up to 12 photos taken from the sellable rooms of the type, in a stable order. */
  public List<String> images(long typeId) {
    return db.queryForList(
        "select ri.url from room_images ri join rooms r on r.id=ri.room_id where"
            + " r.room_type_id=? and not r.locked order by r.id, ri.position limit 12",
        String.class,
        typeId);
  }
}
