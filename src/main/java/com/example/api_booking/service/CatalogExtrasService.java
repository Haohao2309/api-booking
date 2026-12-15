package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.AmenityRequest;
import com.example.api_booking.dto.ServiceAdminRequest;
import com.example.api_booking.dto.SuggestionAdminRequest;
import com.example.api_booking.repository.CatalogAdminRepository;
import com.example.api_booking.repository.CatalogExtrasRepository;
import com.example.api_booking.repository.CatalogExtrasRepository.Amenity;
import com.example.api_booking.repository.CatalogExtrasRepository.Service;
import com.example.api_booking.repository.CatalogExtrasRepository.Suggestion;
import com.example.api_booking.repository.UserRepository;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import org.springframework.transaction.annotation.Transactional;

/**
 * ADMIN manages what the catalog shows around rooms: extra services (priced into new bookings),
 * nearby suggestions, amenities of each room type and room photos. Existing bookings keep the
 * service names and prices they were made with.
 */
@org.springframework.stereotype.Service
public class CatalogExtrasService {
  static final int MAX_IMAGES = 10;

  private final CatalogExtrasRepository extras;
  private final CatalogAdminRepository catalog;
  private final UserService users;
  private final UserRepository userRows;

  public CatalogExtrasService(
      CatalogExtrasRepository extras, CatalogAdminRepository catalog, UserService users, UserRepository userRows) {
    this.extras = extras;
    this.catalog = catalog;
    this.users = users;
    this.userRows = userRows;
  }

  private void hotel(long id) {
    catalog.hotel(id).orElseThrow(() -> BusinessException.invalid("Khách sạn không tồn tại"));
  }

  // ---- Services ----

  public PageResponse<Service> services(PageQuery p, Long hotel, Boolean active) {
    users.require("ADMIN");
    return extras.services(p, hotel, active);
  }

  @Transactional
  public Service createService(ServiceAdminRequest r) {
    var admin = users.require("ADMIN");
    hotel(r.hotelId());
    long id = extras.createService(r);
    userRows.audit(admin.id(), "SERVICE_CREATED", id);
    return extras.service(id).orElseThrow();
  }

  @Transactional
  public Service updateService(long id, ServiceAdminRequest r) {
    var admin = users.require("ADMIN");
    var current = extras.service(id).orElseThrow(() -> missing("SERVICE_NOT_FOUND", "Không tìm thấy dịch vụ"));
    if (current.hotelId() != r.hotelId()) throw BusinessException.invalid("Không đổi khách sạn của dịch vụ");
    extras.updateService(id, r);
    userRows.audit(admin.id(), "SERVICE_UPDATED", id);
    return extras.service(id).orElseThrow();
  }

  // ---- Suggestions ----

  public PageResponse<Suggestion> suggestions(PageQuery p, Long hotel, Boolean active) {
    users.require("ADMIN");
    return extras.suggestions(p, hotel, active);
  }

  @Transactional
  public Suggestion createSuggestion(SuggestionAdminRequest r) {
    var admin = users.require("ADMIN");
    hotel(r.hotelId());
    coordinates(r);
    long id = extras.createSuggestion(r);
    userRows.audit(admin.id(), "SUGGESTION_CREATED", id);
    return extras.suggestion(id).orElseThrow();
  }

  @Transactional
  public Suggestion updateSuggestion(long id, SuggestionAdminRequest r) {
    var admin = users.require("ADMIN");
    var current = extras.suggestion(id).orElseThrow(() -> missing("SUGGESTION_NOT_FOUND", "Không tìm thấy gợi ý"));
    if (current.hotelId() != r.hotelId()) throw BusinessException.invalid("Không đổi khách sạn của gợi ý");
    coordinates(r);
    extras.updateSuggestion(id, r);
    userRows.audit(admin.id(), "SUGGESTION_UPDATED", id);
    return extras.suggestion(id).orElseThrow();
  }

  private static void coordinates(SuggestionAdminRequest r) {
    if ((r.latitude() == null) != (r.longitude() == null))
      throw BusinessException.invalid("Cần nhập đủ cả vĩ độ và kinh độ, hoặc bỏ trống cả hai");
  }

  // ---- Amenities ----

  public List<Amenity> amenities() {
    users.require("ADMIN");
    return extras.amenities();
  }

  @Transactional
  public Amenity createAmenity(AmenityRequest r) {
    var admin = users.require("ADMIN");
    long id = extras.createAmenity(r);
    userRows.audit(admin.id(), "AMENITY_CREATED", id);
    return extras.amenity(id).orElseThrow();
  }

  @Transactional
  public Amenity updateAmenity(long id, AmenityRequest r) {
    var admin = users.require("ADMIN");
    extras.amenity(id).orElseThrow(() -> missing("AMENITY_NOT_FOUND", "Không tìm thấy tiện ích"));
    extras.updateAmenity(id, r);
    userRows.audit(admin.id(), "AMENITY_UPDATED", id);
    return extras.amenity(id).orElseThrow();
  }

  public List<Long> typeAmenities(long type) {
    users.require("ADMIN");
    roomType(type);
    return extras.typeAmenities(type);
  }

  @Transactional
  public List<Long> setTypeAmenities(long type, List<Long> ids) {
    var admin = users.require("ADMIN");
    roomType(type);
    var unique = new LinkedHashSet<>(ids);
    if (unique.size() > 50) throw BusinessException.invalid("Tối đa 50 tiện ích");
    if (extras.existingAmenities(unique) != unique.size()) throw BusinessException.invalid("Tiện ích không tồn tại");
    extras.replaceTypeAmenities(type, unique);
    userRows.audit(admin.id(), "ROOM_TYPE_AMENITIES", type);
    return extras.typeAmenities(type);
  }

  // ---- Room photos ----

  public List<String> images(long room) {
    users.require("ADMIN");
    room(room);
    return extras.images(room);
  }

  @Transactional
  public List<String> setImages(long room, List<String> urls) {
    var admin = users.require("ADMIN");
    room(room);
    if (urls.size() > MAX_IMAGES) throw BusinessException.invalid("Tối đa " + MAX_IMAGES + " ảnh mỗi phòng");
    for (String url : urls)
      if (url == null || url.length() > 500 || !url.strip().matches("https://\\S+"))
        throw BusinessException.invalid("Ảnh phải là đường dẫn https:// (tối đa 500 ký tự)");
    extras.replaceImages(room, urls);
    userRows.audit(admin.id(), "ROOM_IMAGES_UPDATED", room);
    return extras.images(room);
  }

  private void roomType(long id) {
    catalog.roomType(id).orElseThrow(() -> missing("ROOM_TYPE_NOT_FOUND", "Không tìm thấy loại phòng"));
  }

  private void room(long id) {
    catalog.room(id, LocalDate.now()).orElseThrow(() -> missing("ROOM_NOT_FOUND", "Không tìm thấy phòng"));
  }

  private static BusinessException missing(String code, String message) {
    return new BusinessException(404, code, message);
  }
}
