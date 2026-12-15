package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import com.example.api_booking.dto.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Admin side of hotel services, nearby suggestions, amenities and room photos. */
@Repository
public class CatalogExtrasRepository {
  private final JdbcTemplate db;

  public CatalogExtrasRepository(JdbcTemplate db) {
    this.db = db;
  }

  private static String blank(String v) {
    return v == null || v.isBlank() ? null : v.strip();
  }

  private <T> PageResponse<T> page(String table, String select, String hotelCol, PageQuery p, Long hotel, Boolean active, RowMapper<T> mapper) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (hotel != null) {
      where.append(" and x.").append(hotelCol).append("=?");
      args.add(hotel);
    }
    if (active != null) {
      where.append(" and x.active=?");
      args.add(active);
    }
    long count = db.queryForObject("select count(*) from " + table + " x" + where, Long.class, args.toArray());
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(select + where + " order by x." + p.order().replace(", id", ", x.id") + " limit ? offset ?", mapper, args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  // ---- Services ----

  public record Service(
      long id, long hotelId, String hotelName, String name, String description,
      BigDecimal unitPrice, String unit, String imageUrl, boolean active) {}

  private static final RowMapper<Service> SERVICE =
      (r, n) ->
          new Service(
              r.getLong("id"), r.getLong("hotel_id"), r.getString("hotel_name"), r.getString("name"),
              r.getString("description"), r.getBigDecimal("unit_price"), r.getString("unit"),
              r.getString("image_url"), r.getBoolean("active"));

  private static final String SERVICES =
      "select x.*, h.name hotel_name from hotel_services x join hotels h on h.id=x.hotel_id";

  public PageResponse<Service> services(PageQuery p, Long hotel, Boolean active) {
    return page("hotel_services", SERVICES, "hotel_id", p, hotel, active, SERVICE);
  }

  public Optional<Service> service(long id) {
    return db.query(SERVICES + " where x.id=?", SERVICE, id).stream().findFirst();
  }

  public long createService(ServiceAdminRequest r) {
    return InsertSupport.insert(
        db,
        "insert into hotel_services(hotel_id,name,description,unit_price,unit,image_url,active) values(?,?,?,?,?,?,?)",
        r.hotelId(), r.name().strip(), blank(r.description()), r.unitPrice(), r.unit().strip(), blank(r.imageUrl()), r.active());
  }

  public void updateService(long id, ServiceAdminRequest r) {
    db.update(
        "update hotel_services set name=?,description=?,unit_price=?,unit=?,image_url=?,active=?,"
            + "updated_at=current_timestamp where id=?",
        r.name().strip(), blank(r.description()), r.unitPrice(), r.unit().strip(), blank(r.imageUrl()), r.active(), id);
  }

  // ---- Nearby suggestions ----

  public record Suggestion(
      long id, long hotelId, String hotelName, String name, String category, String description,
      String address, BigDecimal latitude, BigDecimal longitude, String imageUrl, boolean active) {}

  private static final RowMapper<Suggestion> SUGGESTION =
      (r, n) ->
          new Suggestion(
              r.getLong("id"), r.getLong("hotel_id"), r.getString("hotel_name"), r.getString("name"),
              r.getString("category"), r.getString("description"), r.getString("address"),
              r.getBigDecimal("latitude"), r.getBigDecimal("longitude"), r.getString("image_url"),
              r.getBoolean("active"));

  private static final String SUGGESTIONS =
      "select x.*, h.name hotel_name from nearby_suggestions x join hotels h on h.id=x.hotel_id";

  public PageResponse<Suggestion> suggestions(PageQuery p, Long hotel, Boolean active) {
    return page("nearby_suggestions", SUGGESTIONS, "hotel_id", p, hotel, active, SUGGESTION);
  }

  public Optional<Suggestion> suggestion(long id) {
    return db.query(SUGGESTIONS + " where x.id=?", SUGGESTION, id).stream().findFirst();
  }

  public long createSuggestion(SuggestionAdminRequest r) {
    return InsertSupport.insert(
        db,
        "insert into nearby_suggestions(hotel_id,name,category,description,address,latitude,longitude,image_url,active)"
            + " values(?,?,?,?,?,?,?,?,?)",
        r.hotelId(), r.name().strip(), r.category().strip(), blank(r.description()), blank(r.address()),
        r.latitude(), r.longitude(), blank(r.imageUrl()), r.active());
  }

  public void updateSuggestion(long id, SuggestionAdminRequest r) {
    db.update(
        "update nearby_suggestions set name=?,category=?,description=?,address=?,latitude=?,longitude=?,"
            + "image_url=?,active=?,updated_at=current_timestamp where id=?",
        r.name().strip(), r.category().strip(), blank(r.description()), blank(r.address()),
        r.latitude(), r.longitude(), blank(r.imageUrl()), r.active(), id);
  }

  // ---- Amenities ----

  public record Amenity(long id, String name, String icon, boolean active, long roomTypes) {}

  private static final RowMapper<Amenity> AMENITY =
      (r, n) ->
          new Amenity(r.getLong("id"), r.getString("name"), r.getString("icon"), r.getBoolean("active"), r.getLong("used"));

  private static final String AMENITIES =
      "select a.*, (select count(*) from room_type_amenities l where l.amenity_id=a.id) used from amenities a";

  public List<Amenity> amenities() {
    return db.query(AMENITIES + " order by a.name, a.id", AMENITY);
  }

  public Optional<Amenity> amenity(long id) {
    return db.query(AMENITIES + " where a.id=?", AMENITY, id).stream().findFirst();
  }

  public long createAmenity(AmenityRequest r) {
    return InsertSupport.insert(
        db, "insert into amenities(name,icon,active) values(?,?,?)", r.name().strip(), blank(r.icon()), r.active());
  }

  public void updateAmenity(long id, AmenityRequest r) {
    db.update("update amenities set name=?,icon=?,active=? where id=?", r.name().strip(), blank(r.icon()), r.active(), id);
  }

  public List<Long> typeAmenities(long type) {
    return db.queryForList(
        "select amenity_id from room_type_amenities where room_type_id=? order by amenity_id", Long.class, type);
  }

  public long existingAmenities(Collection<Long> ids) {
    if (ids.isEmpty()) return 0;
    return db.queryForObject(
        "select count(*) from amenities where id in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
        Long.class,
        ids.toArray());
  }

  public void replaceTypeAmenities(long type, Collection<Long> ids) {
    db.update("delete from room_type_amenities where room_type_id=?", type);
    for (long id : ids)
      db.update("insert into room_type_amenities(room_type_id,amenity_id) values(?,?)", type, id);
  }

  // ---- Room photos ----

  public List<String> images(long room) {
    return db.queryForList("select url from room_images where room_id=? order by position", String.class, room);
  }

  public void replaceImages(long room, List<String> urls) {
    db.update("delete from room_images where room_id=?", room);
    for (int i = 0; i < urls.size(); i++)
      db.update("insert into room_images(room_id,position,url) values(?,?,?)", room, i, urls.get(i).strip());
  }
}
