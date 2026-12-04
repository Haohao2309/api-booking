package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.VersionPrecondition;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.HotelRequest;
import com.example.api_booking.dto.PartnerRequest;
import com.example.api_booking.dto.RoomAdminRequest;
import com.example.api_booking.dto.RoomTypeRequest;
import com.example.api_booking.service.AccountAdminService;
import com.example.api_booking.service.CatalogAdminService;
import com.example.api_booking.service.PartnerService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * ADMIN only (SecurityConfig and every service check it). Updates need {@code If-Match} with the
 * {@code version} the admin last loaded, as {@code "3"}; a stale version gets 409 VERSION_CONFLICT.
 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
  private static final Map<String, String> CATALOG_SORTS = Map.of("id", "id", "name", "name");
  private static final Map<String, String> ROOM_SORTS = Map.of("id", "id", "code", "code");
  private static final Map<String, String> ACCOUNT_SORTS =
      Map.of("id", "id", "email", "email", "createdAt", "created_at");

  private final CatalogAdminService catalog;
  private final AccountAdminService accounts;
  private final PartnerService partners;

  public AdminController(CatalogAdminService catalog, AccountAdminService accounts, PartnerService partners) {
    this.catalog = catalog;
    this.accounts = accounts;
    this.partners = partners;
  }

  static PageQuery page(int page, int size, String sort, Map<String, String> sorts) {
    String[] parts = sort.split(",", -1);
    String column = parts.length == 2 ? sorts.get(parts[0]) : null;
    if (column == null) throw BusinessException.invalid("Sort không hợp lệ");
    return PageQuery.of(page, size, column + "," + parts[1], sorts.values().toArray(String[]::new));
  }

  private static ResponseEntity<?> created(String message, Object body, long version) {
    return ResponseEntity.status(201).eTag("\"" + version + "\"").body(ApiResponse.success(message, body, 201));
  }

  private static ResponseEntity<?> ok(String message, Object body, long version) {
    return ResponseEntity.ok().eTag("\"" + version + "\"").body(ApiResponse.success(message, body, 200));
  }

  // ---- Hotels ----

  @GetMapping("/hotels")
  public Object hotels(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "id,asc") String sort,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(catalog.hotels(page(page, size, sort, CATALOG_SORTS), q));
  }

  @GetMapping("/hotels/{id}")
  public ResponseEntity<?> hotel(@PathVariable long id) {
    var h = catalog.hotel(id);
    return ok("Thành công", h, h.version());
  }

  @PostMapping("/hotels")
  public ResponseEntity<?> createHotel(@Valid @RequestBody HotelRequest body) {
    var h = catalog.createHotel(body);
    return created("Đã tạo khách sạn", h, h.version());
  }

  @PutMapping("/hotels/{id}")
  public ResponseEntity<?> updateHotel(
      @PathVariable long id,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody HotelRequest body) {
    var h = catalog.updateHotel(id, VersionPrecondition.parse(ifMatch), body);
    return ok("Đã cập nhật khách sạn", h, h.version());
  }

  // ---- Room types ----

  @GetMapping("/room-types")
  public Object roomTypes(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "id,asc") String sort,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) Boolean active) {
    return ApiResponse.ok(catalog.roomTypes(page(page, size, sort, CATALOG_SORTS), hotelId, active));
  }

  @GetMapping("/room-types/{id}")
  public ResponseEntity<?> roomType(@PathVariable long id) {
    var t = catalog.roomType(id);
    return ok("Thành công", t, t.version());
  }

  @PostMapping("/room-types")
  public ResponseEntity<?> createRoomType(@Valid @RequestBody RoomTypeRequest body) {
    var t = catalog.createRoomType(body);
    return created("Đã tạo loại phòng", t, t.version());
  }

  @PutMapping("/room-types/{id}")
  public ResponseEntity<?> updateRoomType(
      @PathVariable long id,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody RoomTypeRequest body) {
    var t = catalog.updateRoomType(id, VersionPrecondition.parse(ifMatch), body);
    return ok("Đã cập nhật loại phòng", t, t.version());
  }

  // ---- Physical rooms ----

  @GetMapping("/rooms")
  public Object rooms(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "code,asc") String sort,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) Long roomTypeId,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(catalog.rooms(page(page, size, sort, ROOM_SORTS), hotelId, roomTypeId, q));
  }

  @GetMapping("/rooms/{id}")
  public ResponseEntity<?> room(@PathVariable long id) {
    var r = catalog.room(id);
    return ok("Thành công", r, r.version());
  }

  @PostMapping("/rooms")
  public ResponseEntity<?> createRoom(@Valid @RequestBody RoomAdminRequest body) {
    var r = catalog.createRoom(body);
    return created("Đã tạo phòng", r, r.version());
  }

  @PutMapping("/rooms/{id}")
  public ResponseEntity<?> updateRoom(
      @PathVariable long id,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody RoomAdminRequest body) {
    var r = catalog.updateRoom(id, VersionPrecondition.parse(ifMatch), body);
    return ok("Đã cập nhật phòng", r, r.version());
  }

  @PostMapping("/rooms/{id}/lock")
  public ResponseEntity<?> lockRoom(@PathVariable long id) {
    var r = catalog.lockRoom(id, true);
    return ok("Đã ngừng bán phòng", r, r.version());
  }

  @PostMapping("/rooms/{id}/unlock")
  public ResponseEntity<?> unlockRoom(@PathVariable long id) {
    var r = catalog.lockRoom(id, false);
    return ok("Đã mở bán lại phòng", r, r.version());
  }

  // ---- Accounts ----

  @GetMapping("/users")
  public Object users(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "id,asc") String sort,
      @RequestParam(required = false) String q,
      @RequestParam(required = false) String role,
      @RequestParam(required = false) Boolean enabled) {
    return ApiResponse.ok(
        accounts.list(page(page, size, sort, ACCOUNT_SORTS), q, role == null || role.isBlank() ? null : role, enabled));
  }

  public record RoleRequest(@NotBlank String role) {}

  @PutMapping("/users/{id}/role")
  public Object setRole(@PathVariable long id, @Valid @RequestBody RoleRequest body) {
    return ApiResponse.success("Đã đổi vai trò", accounts.setRole(id, body.role()), 200);
  }

  @PostMapping("/users/{id}/lock")
  public Object lockUser(@PathVariable long id) {
    return ApiResponse.success("Đã khóa tài khoản", accounts.setEnabled(id, false), 200);
  }

  @PostMapping("/users/{id}/unlock")
  public Object unlockUser(@PathVariable long id) {
    return ApiResponse.success("Đã mở khóa tài khoản", accounts.setEnabled(id, true), 200);
  }

  // ---- Partners ----

  @GetMapping("/partners")
  public Object partners(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "id,asc") String sort,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(partners.list(page(page, size, sort, CATALOG_SORTS), q));
  }

  @GetMapping("/partners/{id}")
  public ResponseEntity<?> partner(@PathVariable long id) {
    var p = partners.get(id);
    return ok("Thành công", p, p.version());
  }

  @PostMapping("/partners")
  public ResponseEntity<?> createPartner(@Valid @RequestBody PartnerRequest body) {
    var p = partners.create(body);
    return created("Đã tạo đối tác", p, p.version());
  }

  @PutMapping("/partners/{id}")
  public ResponseEntity<?> updatePartner(
      @PathVariable long id,
      @RequestHeader(value = "If-Match", required = false) String ifMatch,
      @Valid @RequestBody PartnerRequest body) {
    var p = partners.update(id, VersionPrecondition.parse(ifMatch), body);
    return ok("Đã cập nhật đối tác", p, p.version());
  }

  @GetMapping("/partners/{id}/rooms")
  public Object partnerRooms(
      @PathVariable long id,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size) {
    return ApiResponse.ok(partners.rooms(id, PageQuery.of(page, size, "id,asc", "id")));
  }

  @PutMapping("/partners/{id}/rooms/{roomId}")
  public Object link(@PathVariable long id, @PathVariable long roomId) {
    partners.link(id, roomId);
    return ApiResponse.success("Đã liên kết phòng", null, 200);
  }

  @DeleteMapping("/partners/{id}/rooms/{roomId}")
  public Object unlink(@PathVariable long id, @PathVariable long roomId) {
    partners.unlink(id, roomId);
    return ApiResponse.success("Đã bỏ liên kết phòng", null, 200);
  }
}
