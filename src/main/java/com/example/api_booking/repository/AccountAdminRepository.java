package com.example.api_booking.repository;

import com.example.api_booking.common.api.*;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Account list and guarded role/lock changes for ADMIN. Never selects password hashes. */
@Repository
public class AccountAdminRepository {
  private final JdbcTemplate db;

  public AccountAdminRepository(JdbcTemplate db) {
    this.db = db;
  }

  public record Account(
      long id,
      String email,
      String fullName,
      String phone,
      String role,
      boolean enabled,
      Instant createdAt,
      Instant lastLogin) {}

  private static Instant instant(Timestamp t) {
    return t == null ? null : t.toInstant();
  }

  private static final RowMapper<Account> MAPPER =
      (r, n) ->
          new Account(
              r.getLong("id"),
              r.getString("email"),
              r.getString("full_name"),
              r.getString("phone"),
              r.getString("role"),
              r.getBoolean("enabled"),
              instant(r.getTimestamp("created_at")),
              instant(r.getTimestamp("last_login")));

  private static final String SELECT =
      "select id,email,full_name,phone,role,enabled,created_at,last_login from app_users";

  public Optional<Account> find(long id) {
    return db.query(SELECT + " where id=?", MAPPER, id).stream().findFirst();
  }

  /** {@code q} matches part of the email or the name; {@code role} the primary role. */
  public PageResponse<Account> list(PageQuery p, String q, String role, Boolean enabled) {
    StringBuilder where = new StringBuilder(" where 1=1");
    List<Object> args = new ArrayList<>();
    if (q != null) {
      where.append(
          " and (lower(email) like lower(?) escape '!' or lower(coalesce(full_name,'')) like"
              + " lower(?) escape '!')");
      String like = CatalogAdminRepository.like(q);
      args.add(like);
      args.add(like);
    }
    if (role != null) {
      where.append(" and role=?");
      args.add(role);
    }
    if (enabled != null) {
      where.append(" and enabled=?");
      args.add(enabled);
    }
    long count = db.queryForObject("select count(*) from app_users" + where, Long.class, args.toArray());
    args.add(p.size());
    args.add(p.offset());
    return PageResponse.of(
        db.query(SELECT + where + " order by " + p.order() + " limit ? offset ?", MAPPER, args.toArray()),
        p.page(),
        p.size(),
        count);
  }

  /** Enabled admins other than {@code except}; callers hold the role-administration lock. */
  public long otherEnabledAdmins(long except) {
    return db.queryForObject(
        "select count(*) from app_users u where u.id<>? and u.enabled=true and exists(select 1"
            + " from user_roles ur join roles r on r.id=ur.role_id where ur.user_id=u.id and"
            + " r.name='ADMIN')",
        Long.class,
        except);
  }

  /** One role per account; existing sessions end (security version bump). */
  public void setRole(long id, String role) {
    db.update("delete from user_roles where user_id=?", id);
    db.update("insert into user_roles(user_id,role_id) select ?,id from roles where name=?", id, role);
    db.update(
        "update app_users set role=?,security_version=security_version+1,updated_at=current_timestamp"
            + " where id=?",
        role,
        id);
  }
}
