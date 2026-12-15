package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.dto.BookingRequest;
import com.example.api_booking.service.BookingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/bookings")
public class BookingController {
  /** Public sort names → booking columns. */
  static final Map<String, String> SORTS =
      Map.of("createdAt", "created_at", "checkIn", "check_in", "id", "id");

  private final BookingService bookings;

  public BookingController(BookingService bookings) {
    this.bookings = bookings;
  }

  static PageQuery page(int page, int size, String sort) {
    String[] parts = sort.split(",", -1);
    String column = parts.length == 2 ? SORTS.get(parts[0]) : null;
    if (column == null) throw BusinessException.invalid("Sort không hợp lệ");
    return PageQuery.of(page, size, column + "," + parts[1], SORTS.values().toArray(String[]::new));
  }

  @PostMapping
  public ResponseEntity<?> create(
      @RequestHeader(value = "Idempotency-Key", required = false) String key,
      @Valid @RequestBody BookingRequest request) {
    var result = bookings.create(request, key);
    var body =
        result.created()
            ? ApiResponse.success("Đã gửi yêu cầu đặt phòng", result.booking(), 201)
            : ApiResponse.ok(result.booking());
    return ResponseEntity.status(body.status()).body(body);
  }

  @GetMapping("/me")
  public Object mine(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "10") int size,
      @RequestParam(defaultValue = "createdAt,desc") String sort,
      @RequestParam(required = false) String status) {
    return ApiResponse.ok(bookings.mine(page(page, size, sort), status));
  }

  @GetMapping("/{id}")
  public Object get(@PathVariable long id) {
    return ApiResponse.ok(bookings.get(id));
  }

  @PostMapping("/{id}/cancel")
  public Object cancel(@PathVariable long id, @Valid @RequestBody(required = false) CancelRequest body) {
    return ApiResponse.success(
        "Đã hủy đơn đặt phòng", bookings.cancel(id, body == null ? null : body.reason()), 200);
  }

  // ---- Staff (ADMIN, RECEPTIONIST) ----

  @GetMapping
  public Object list(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "checkIn,asc") String sort,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(bookings.list(page(page, size, sort), status, hotelId, q));
  }

  @PostMapping("/{id}/confirm")
  public Object confirm(@PathVariable long id) {
    return ApiResponse.success("Đã xác nhận đơn", bookings.confirm(id), 200);
  }

  @PostMapping("/{id}/check-in")
  public Object checkIn(@PathVariable long id) {
    return ApiResponse.success("Đã nhận phòng", bookings.checkIn(id), 200);
  }

  @PostMapping("/{id}/check-out")
  public Object checkOut(@PathVariable long id) {
    return ApiResponse.success("Đã trả phòng", bookings.checkOut(id), 200);
  }

  @GetMapping("/{id}/rooms/{roomId}/options")
  public Object roomOptions(@PathVariable long id, @PathVariable long roomId) {
    return ApiResponse.ok(bookings.roomOptions(id, roomId));
  }

  public record MoveRequest(@jakarta.validation.constraints.NotNull Long toRoomId) {}

  @PostMapping("/{id}/rooms/{roomId}/move")
  public Object moveRoom(@PathVariable long id, @PathVariable long roomId, @Valid @RequestBody MoveRequest body) {
    return ApiResponse.success("Đã đổi phòng", bookings.moveRoom(id, roomId, body.toRoomId()), 200);
  }

  @GetMapping("/{id}/change-quote")
  public Object quote(
      @PathVariable long id,
      @RequestParam java.time.LocalDate checkIn,
      @RequestParam java.time.LocalDate checkOut) {
    return ApiResponse.ok(bookings.quoteDates(id, checkIn, checkOut));
  }

  public record ChangeDatesRequest(
      @jakarta.validation.constraints.NotNull java.time.LocalDate checkIn,
      @jakarta.validation.constraints.NotNull java.time.LocalDate checkOut) {}

  @PostMapping("/{id}/change-dates")
  public Object changeDates(@PathVariable long id, @Valid @RequestBody ChangeDatesRequest body) {
    return ApiResponse.success("Đã đổi ngày lưu trú", bookings.changeDates(id, body.checkIn(), body.checkOut()), 200);
  }

  public record CancelRequest(@Size(max = 500) String reason) {}
}
