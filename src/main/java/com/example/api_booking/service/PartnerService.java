package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.PartnerRequest;
import com.example.api_booking.entity.Partner;
import com.example.api_booking.repository.CatalogAdminRepository;
import com.example.api_booking.repository.PartnerRepository;
import com.example.api_booking.repository.UserRepository;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** ADMIN manages partners (suppliers, owners) and which physical rooms each one is linked to. */
@Service
public class PartnerService {
  private final PartnerRepository partners;
  private final CatalogAdminRepository catalog;
  private final UserService users;
  private final UserRepository userRows;

  public PartnerService(
      PartnerRepository partners, CatalogAdminRepository catalog, UserService users, UserRepository userRows) {
    this.partners = partners;
    this.catalog = catalog;
    this.users = users;
    this.userRows = userRows;
  }

  public PageResponse<Partner> list(PageQuery p, String q) {
    users.require("ADMIN");
    String text = CatalogAdminService.text(q);
    return partners.list(p, text == null ? "" : text);
  }

  public Partner get(long id) {
    users.require("ADMIN");
    return partners.find(id);
  }

  @Transactional
  public Partner create(PartnerRequest r) {
    var admin = users.require("ADMIN");
    long id = partners.create(r);
    userRows.audit(admin.id(), "PARTNER_CREATED", id);
    return partners.find(id);
  }

  @Transactional
  public Partner update(long id, long version, PartnerRequest r) {
    var admin = users.require("ADMIN");
    partners.find(id);
    partners.update(id, version, r);
    userRows.audit(admin.id(), "PARTNER_UPDATED", id);
    return partners.find(id);
  }

  public PageResponse<CatalogAdminRepository.AdminRoom> rooms(long id, PageQuery p) {
    users.require("ADMIN");
    partners.find(id);
    return partners.rooms(id, p, LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")));
  }

  @Transactional
  public void link(long id, long room) {
    var admin = users.require("ADMIN");
    partners.find(id);
    catalog.room(room, LocalDate.now()).orElseThrow(() -> new BusinessException(404, "ROOM_NOT_FOUND", "Không tìm thấy phòng"));
    if (partners.linked(id, room)) throw BusinessException.conflict("Phòng đã liên kết với đối tác này");
    partners.link(id, room);
    userRows.audit(admin.id(), "PARTNER_ROOM_LINKED", id);
  }

  @Transactional
  public void unlink(long id, long room) {
    var admin = users.require("ADMIN");
    partners.find(id);
    partners.unlink(id, room);
    userRows.audit(admin.id(), "PARTNER_ROOM_UNLINKED", id);
  }
}
