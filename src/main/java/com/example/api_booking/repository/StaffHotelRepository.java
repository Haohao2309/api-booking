package com.example.api_booking.repository;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Which hotels a receptionist works for. */
@Repository
public class StaffHotelRepository {
  private final JdbcTemplate db;

  public StaffHotelRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record HotelRef(long id, String name, String city) {}

  public Set<Long> hotelIds(long user) {
    return new LinkedHashSet<>(
        db.queryForList("select hotel_id from staff_hotels where user_id=? order by hotel_id", Long.class, user));
  }

  /** Hotels of the given ids (all hotels when {@code ids} is null), by name. */
  public List<HotelRef> hotels(Collection<Long> ids) {
    if (ids != null && ids.isEmpty()) return List.of();
    String where = ids == null ? "" : " where id in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")";
    return db.query(
        "select id,name,city from hotels" + where + " order by name, id",
        (r, n) -> new HotelRef(r.getLong("id"), r.getString("name"), r.getString("city")),
        ids == null ? new Object[0] : ids.toArray());
  }

  public long existing(Collection<Long> ids) {
    if (ids.isEmpty()) return 0;
    return db.queryForObject(
        "select count(*) from hotels where id in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")",
        Long.class,
        ids.toArray());
  }

  public void replace(long user, Collection<Long> ids) {
    db.update("delete from staff_hotels where user_id=?", user);
    for (long id : ids) db.update("insert into staff_hotels(user_id,hotel_id) values(?,?)", user, id);
  }

  /** SQL fragment "and col in (...)" plus its arguments; "and 1=0" for an empty set. */
  public static String inClause(String column, Collection<Long> ids, List<Object> args) {
    if (ids == null) return "";
    if (ids.isEmpty()) return " and 1=0";
    args.addAll(ids);
    return " and " + column + " in (" + String.join(",", Collections.nCopies(ids.size(), "?")) + ")";
  }
}
