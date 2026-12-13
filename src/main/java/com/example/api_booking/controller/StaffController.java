package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.repository.StaffHotelRepository;
import com.example.api_booking.service.HousekeepingService;
import com.example.api_booking.service.StaffAccess;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.*;

/** ADMIN and RECEPTIONIST: own hotels and the housekeeping board. */
@RestController
public class StaffController {
  private final StaffAccess access;
  private final StaffHotelRepository staffHotels;
  private final HousekeepingService housekeeping;

  public StaffController(StaffAccess access, StaffHotelRepository staffHotels, HousekeepingService housekeeping) {
    this.access = access;
    this.staffHotels = staffHotels;
    this.housekeeping = housekeeping;
  }

  /** Hotels the signed-in staff member works on (every hotel for ADMIN). */
  @GetMapping("/api/v1/staff/hotels")
  public Object hotels() {
    return ApiResponse.ok(staffHotels.hotels(access.require().hotels()));
  }

  @GetMapping("/api/v1/housekeeping/rooms")
  public Object rooms(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "50") int size,
      @RequestParam(required = false) Long hotelId,
      @RequestParam(required = false) String status,
      @RequestParam(required = false) String q) {
    return ApiResponse.ok(
        housekeeping.board(PageQuery.of(page, size, "id,asc", "id"), hotelId, status == null || status.isBlank() ? null : status, q));
  }

  public record HousekeepingRequest(@NotBlank String status, @Size(max = 255) String note) {}

  @PutMapping("/api/v1/housekeeping/rooms/{id}")
  public Object update(@PathVariable long id, @Valid @RequestBody HousekeepingRequest body) {
    housekeeping.update(id, body.status(), body.note());
    return ApiResponse.success("Đã cập nhật buồng phòng", null, 200);
  }
}
