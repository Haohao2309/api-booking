package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.HotelRequest;
import com.example.api_booking.dto.RoomAdminRequest;
import com.example.api_booking.dto.RoomTypeRequest;
import com.example.api_booking.repository.CatalogAdminRepository;
import com.example.api_booking.repository.CatalogAdminRepository.AdminRoom;
import com.example.api_booking.repository.CatalogAdminRepository.Hotel;
import com.example.api_booking.repository.CatalogAdminRepository.RoomType;
import com.example.api_booking.repository.UserRepository;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * ADMIN manages hotels, room types (price and capacity used for new bookings) and the physical
 * rooms sold under each type. Bookings keep the prices and times they were made with, so editing
 * the catalog never changes an existing booking.
 */
@Service
public class CatalogAdminService {
  private final CatalogAdminRepository catalog;
  private final UserService users;
  private final UserRepository userRows;

  public CatalogAdminService(CatalogAdminRepository catalog, UserService users, UserRepository userRows) {
    this.catalog = catalog;
    this.users = users;
    this.userRows = userRows;
  }

  // ---- Hotels ----

  public PageResponse<Hotel> hotels(PageQuery p, String q) {
    users.require("ADMIN");
    return catalog.hotels(p, text(q));
  }

  public Hotel hotel(long id) {
    users.require("ADMIN");
    return catalog.hotel(id).orElseThrow(CatalogAdminService::hotelMissing);
  }

  @Transactional
  public Hotel createHotel(HotelRequest r) {
    var admin = users.require("ADMIN");
    check(r);
    long id = catalog.createHotel(r);
    userRows.audit(admin.id(), "HOTEL_CREATED", id);
    return catalog.hotel(id).orElseThrow();
  }

  @Transactional
  public Hotel updateHotel(long id, long version, HotelRequest r) {
    var admin = users.require("ADMIN");
    catalog.hotel(id).orElseThrow(CatalogAdminService::hotelMissing);
    check(r);
    if (!catalog.updateHotel(id, version, r)) throw stale();
    userRows.audit(admin.id(), "HOTEL_UPDATED", id);
    return catalog.hotel(id).orElseThrow();
  }

  private static void check(HotelRequest r) {
    try {
      ZoneId.of(r.timezone().strip());
    } catch (DateTimeException e) {
      throw BusinessException.invalid("Múi giờ không hợp lệ, ví dụ Asia/Ho_Chi_Minh");
    }
    if ((r.latitude() == null) != (r.longitude() == null))
      throw BusinessException.invalid("Cần nhập đủ cả vĩ độ và kinh độ, hoặc bỏ trống cả hai");
  }

  // ---- Room types ----

  public PageResponse<RoomType> roomTypes(PageQuery p, Long hotelId, Boolean active) {
    users.require("ADMIN");
    return catalog.roomTypes(p, hotelId, active);
  }

  public RoomType roomType(long id) {
    users.require("ADMIN");
    return catalog.roomType(id).orElseThrow(CatalogAdminService::typeMissing);
  }

  @Transactional
  public RoomType createRoomType(RoomTypeRequest r) {
    var admin = users.require("ADMIN");
    catalog.hotel(r.hotelId()).orElseThrow(() -> BusinessException.invalid("Khách sạn không tồn tại"));
    long id = catalog.createRoomType(r);
    userRows.audit(admin.id(), "ROOM_TYPE_CREATED", id);
    return catalog.roomType(id).orElseThrow();
  }

  /** Price and capacity changes apply to new bookings only; the hotel cannot change. */
  @Transactional
  public RoomType updateRoomType(long id, long version, RoomTypeRequest r) {
    var admin = users.require("ADMIN");
    var current = catalog.roomType(id).orElseThrow(CatalogAdminService::typeMissing);
    if (current.hotelId() != r.hotelId())
      throw BusinessException.invalid("Không đổi khách sạn của loại phòng; hãy tạo loại phòng mới");
    if (!catalog.updateRoomType(id, version, r)) throw stale();
    userRows.audit(admin.id(), "ROOM_TYPE_UPDATED", id);
    return catalog.roomType(id).orElseThrow();
  }

  // ---- Physical rooms ----

  public PageResponse<AdminRoom> rooms(PageQuery p, Long hotelId, Long roomTypeId, String q) {
    users.require("ADMIN");
    return catalog.rooms(p, hotelId, roomTypeId, text(q), LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")));
  }

  public AdminRoom room(long id) {
    users.require("ADMIN");
    return find(id);
  }

  @Transactional
  public AdminRoom createRoom(RoomAdminRequest r) {
    var admin = users.require("ADMIN");
    var type = activeType(r.roomTypeId());
    long id = catalog.createRoom(r, type);
    userRows.audit(admin.id(), "ROOM_CREATED", id);
    return find(id);
  }

  /** Moving a room to another type is refused while bookings still hold it. */
  @Transactional
  public AdminRoom updateRoom(long id, long version, RoomAdminRequest r) {
    var admin = users.require("ADMIN");
    catalog.lockRoomRow(id);
    var current = find(id);
    var type =
        r.roomTypeId().equals(current.roomTypeId())
            ? catalog.roomType(r.roomTypeId()).orElseThrow(CatalogAdminService::typeMissing)
            : activeType(r.roomTypeId());
    if (!r.roomTypeId().equals(current.roomTypeId()) && current.upcomingBookings() > 0)
      throw BusinessException.conflict(
          "Phòng còn " + current.upcomingBookings() + " đơn chưa trả phòng, không đổi loại phòng được");
    if (!catalog.updateRoom(id, version, r, type)) throw stale();
    userRows.audit(admin.id(), "ROOM_UPDATED", id);
    return find(id);
  }

  /**
   * A locked room is no longer sold. Bookings that already hold it stay valid; the response shows
   * how many so the admin can arrange them.
   */
  @Transactional
  public AdminRoom lockRoom(long id, boolean locked) {
    var admin = users.require("ADMIN");
    catalog.lockRoomRow(id);
    find(id);
    if (!catalog.lockRoom(id, locked))
      throw BusinessException.conflict(locked ? "Phòng đã ngừng bán" : "Phòng đang mở bán");
    userRows.audit(admin.id(), locked ? "ROOM_LOCKED" : "ROOM_UNLOCKED", id);
    return find(id);
  }

  private AdminRoom find(long id) {
    return catalog
        .room(id, LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")))
        .orElseThrow(() -> new BusinessException(404, "ROOM_NOT_FOUND", "Không tìm thấy phòng"));
  }

  private RoomType activeType(long id) {
    var type = catalog.roomType(id).orElseThrow(() -> BusinessException.invalid("Loại phòng không tồn tại"));
    if (!type.active()) throw BusinessException.invalid("Loại phòng đã ngừng bán");
    return type;
  }

  static String text(String q) {
    if (q == null || q.isBlank()) return null;
    if (q.length() > 150) throw BusinessException.invalid("Từ khóa quá dài");
    return q.strip();
  }

  static BusinessException stale() {
    return new BusinessException(409, "VERSION_CONFLICT", "Dữ liệu đã được người khác sửa, vui lòng tải lại");
  }

  private static BusinessException hotelMissing() {
    return new BusinessException(404, "HOTEL_NOT_FOUND", "Không tìm thấy khách sạn");
  }

  private static BusinessException typeMissing() {
    return new BusinessException(404, "ROOM_TYPE_NOT_FOUND", "Không tìm thấy loại phòng");
  }
}
