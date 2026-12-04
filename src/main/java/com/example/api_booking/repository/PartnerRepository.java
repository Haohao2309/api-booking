package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.PartnerRequest;
import com.example.api_booking.entity.Partner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PartnerRepository {
  private final JdbcTemplate db;

  public PartnerRepository(JdbcTemplate db) {
    this.db = db;
  }

  private final org.springframework.jdbc.core.RowMapper<Partner> mapper =
      (r, n) ->
          new Partner(
              r.getLong("id"),
              r.getString("name"),
              r.getString("contact"),
              r.getString("tax_code"),
              r.getString("address"),
              r.getLong("version"));

  public Partner find(long id) {
    return db.query("select * from partners where id=?", mapper, id).stream()
        .findFirst()
        .orElseThrow(() -> new BusinessException(404, "PARTNER_NOT_FOUND", "Không tìm thấy đối tác"));
  }

  public PageResponse<Partner> list(PageQuery p, String search) {
    String pattern = "%" + search.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    String where = " where lower(name) like lower(?) escape '!'";
    long count = db.queryForObject("select count(*) from partners" + where, Long.class, pattern);
    return PageResponse.of(
        db.query(
            "select * from partners" + where + " order by " + p.order() + " limit ? offset ?",
            mapper,
            pattern,
            p.size(),
            p.offset()),
        p.page(),
        p.size(),
        count);
  }

  public long create(PartnerRequest r) {
    return InsertSupport.insert(
        db,
        "insert into partners(name,contact,tax_code,address) values(?,?,?,?)",
        r.name().trim(),
        r.contact().trim(),
        r.taxCode().trim(),
        r.address().trim());
  }

  public void update(long id, long version, PartnerRequest r) {
    if (db.update(
            "update partners set name=?,contact=?,tax_code=?,address=?,version=version+1 where id=?"
                + " and version=?",
            r.name().trim(),
            r.contact().trim(),
            r.taxCode().trim(),
            r.address().trim(),
            id,
            version)
        != 1) throw new BusinessException(409, "VERSION_CONFLICT", "Đối tác đã được người khác sửa, vui lòng tải lại");
  }

  public void link(long partner, long room) {
    db.update("insert into partner_room(partner_id,room_id) values(?,?)", partner, room);
  }

  public void unlink(long partner, long room) {
    if (db.update("delete from partner_room where partner_id=? and room_id=?", partner, room) == 0)
      throw new BusinessException(404, "PARTNER_ROOM_NOT_LINKED", "Phòng chưa liên kết với đối tác");
  }

  public boolean linked(long partner, long room) {
    return db.queryForObject(
            "select count(*) from partner_room where partner_id=? and room_id=?", Long.class, partner, room)
        > 0;
  }

  /** Rooms linked to a partner, with the same columns as the admin room list. */
  public PageResponse<CatalogAdminRepository.AdminRoom> rooms(
      long partner, PageQuery p, java.time.LocalDate today) {
    long total =
        db.queryForObject("select count(*) from partner_room where partner_id=?", Long.class, partner);
    return PageResponse.of(
        db.query(
            "select r.id, r.code, r.name, r.room_type_id, r.floor_number, r.locked, r.version,"
                + " t.name room_type_name, h.id hotel_id, h.name hotel_name, (select count(distinct"
                + " b.id) from bookings b left join booking_rooms br on br.booking_id=b.id where"
                + " (b.room_id=r.id or br.room_id=r.id) and b.status in"
                + " ('PENDING','CONFIRMED','CHECKED_IN') and b.check_out>?) upcoming from"
                + " partner_room pr join rooms r on r.id=pr.room_id left join room_types t on"
                + " t.id=r.room_type_id left join hotels h on h.id=t.hotel_id where pr.partner_id=?"
                + " order by r.id limit ? offset ?",
            (rs, n) ->
                new CatalogAdminRepository.AdminRoom(
                    rs.getLong("id"),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getObject("room_type_id", Long.class),
                    rs.getString("room_type_name"),
                    rs.getObject("hotel_id", Long.class),
                    rs.getString("hotel_name"),
                    rs.getObject("floor_number", Integer.class),
                    rs.getBoolean("locked"),
                    rs.getLong("upcoming"),
                    rs.getLong("version")),
            today,
            partner,
            p.size(),
            p.offset()),
        p.page(),
        p.size(),
        total);
  }
}
