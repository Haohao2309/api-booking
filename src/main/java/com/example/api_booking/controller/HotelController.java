package com.example.api_booking.controller;

import com.example.api_booking.common.api.ApiResponse;
import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.service.HotelService;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.springframework.web.bind.annotation.*;

/** Public catalog: hotels on sale, their room types, and popular destinations. */
@RestController
@RequestMapping("/api/v1")
public class HotelController {
  private final HotelService hotels;

  public HotelController(HotelService hotels) {
    this.hotels = hotels;
  }

  @GetMapping("/hotels")
  public Object hotels(
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "price,asc") String sort,
      @RequestParam(required = false) String destination,
      @RequestParam(required = false) LocalDate checkIn,
      @RequestParam(required = false) LocalDate checkOut,
      @RequestParam(required = false) Integer guests,
      @RequestParam(required = false) Integer rooms,
      @RequestParam(required = false) BigDecimal minPrice,
      @RequestParam(required = false) BigDecimal maxPrice) {
    return ApiResponse.ok(
        hotels.searchHotels(
            PageQuery.of(page, size, sort, "id", "name", "price"),
            destination,
            checkIn,
            checkOut,
            guests,
            rooms,
            minPrice,
            maxPrice));
  }

  @GetMapping("/hotels/{id}")
  public Object hotel(@PathVariable long id) {
    return ApiResponse.ok(hotels.hotel(id));
  }

  @GetMapping("/hotels/{id}/room-types")
  public Object roomTypes(
      @PathVariable long id,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "20") int size,
      @RequestParam(defaultValue = "price,asc") String sort,
      @RequestParam(required = false) LocalDate checkIn,
      @RequestParam(required = false) LocalDate checkOut,
      @RequestParam(required = false) Integer guests,
      @RequestParam(required = false) Integer rooms,
      @RequestParam(required = false) BigDecimal minPrice,
      @RequestParam(required = false) BigDecimal maxPrice) {
    return ApiResponse.ok(
        hotels.searchRoomTypes(
            id,
            PageQuery.of(page, size, sort, "id", "name", "price", "capacity"),
            checkIn,
            checkOut,
            guests,
            rooms,
            minPrice,
            maxPrice));
  }

  @GetMapping("/room-types/{id}")
  public Object roomType(
      @PathVariable long id,
      @RequestParam(required = false) LocalDate checkIn,
      @RequestParam(required = false) LocalDate checkOut) {
    return ApiResponse.ok(hotels.roomType(id, checkIn, checkOut));
  }

  @GetMapping("/destinations")
  public Object destinations(
      @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "12") int size) {
    return ApiResponse.ok(hotels.destinations(PageQuery.of(page, size, "id,asc", "id")));
  }
}
