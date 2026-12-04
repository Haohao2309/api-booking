package com.example.api_booking.service;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.common.api.PageResponse;
import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.HotelCatalogRepository;
import com.example.api_booking.repository.HotelCatalogRepository.Amenity;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public catalog of the hotels on sale (many hotels) and their room types. */
@Service
@Transactional(readOnly = true)
public class HotelService {
  private final HotelCatalogRepository catalog;
  private final ZoneId zone;

  public HotelService(
      HotelCatalogRepository catalog, @Value("${app.booking.zone:Asia/Ho_Chi_Minh}") String zone) {
    this.catalog = catalog;
    this.zone = ZoneId.of(zone);
  }

  public record HotelSummary(
      long id,
      String name,
      String address,
      String city,
      LocalTime checkInTime,
      LocalTime checkOutTime,
      long roomTypeCount,
      long matchingRoomTypes,
      BigDecimal minPrice,
      String coverImage) {}

  public record HotelDetail(
      long id,
      String name,
      String address,
      String city,
      String contactEmail,
      String phone,
      BigDecimal latitude,
      BigDecimal longitude,
      String timezone,
      LocalTime checkInTime,
      LocalTime checkOutTime,
      String cancellationPolicy,
      long roomTypeCount,
      BigDecimal minPrice,
      String coverImage,
      List<Amenity> amenities) {}

  public record RoomTypeSummary(
      long id,
      long hotelId,
      String name,
      String description,
      int capacity,
      BigDecimal price,
      long totalRooms,
      long availableRooms,
      String coverImage,
      List<Amenity> amenities) {}

  public record RoomTypeDetail(
      long id,
      long hotelId,
      String hotelName,
      String name,
      String description,
      int capacity,
      BigDecimal price,
      long totalRooms,
      long availableRooms,
      List<String> images,
      List<Amenity> amenities) {}

  /** Shared validation of the stay criteria; returns the room count (default 1). */
  private int criteria(
      LocalDate start,
      LocalDate end,
      Integer guests,
      Integer rooms,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    requireStay(start, end);
    int roomCount = rooms == null ? 1 : rooms;
    if (roomCount < 1 || roomCount > 10)
      throw BusinessException.invalid("Số phòng phải từ 1 đến 10");
    if (guests != null && (guests < 1 || guests > 100))
      throw BusinessException.invalid("Số khách phải từ 1 đến 100");
    if (minPrice != null && minPrice.signum() < 0
        || maxPrice != null && maxPrice.signum() < 0
        || minPrice != null && maxPrice != null && minPrice.compareTo(maxPrice) > 0)
      throw BusinessException.invalid("Khoảng giá không hợp lệ");
    return roomCount;
  }

  private void requireStay(LocalDate start, LocalDate end) {
    if ((start == null) != (end == null))
      throw BusinessException.invalid("Cần gửi đồng thời checkIn và checkOut");
    if (start != null
        && (start.isBefore(LocalDate.now(zone))
            || !end.isAfter(start)
            || ChronoUnit.DAYS.between(start, end) > 365))
      throw BusinessException.invalid("Khoảng lưu trú phải từ hôm nay, 1–365 đêm");
  }

  public PageResponse<HotelSummary> searchHotels(
      PageQuery page,
      String destination,
      LocalDate start,
      LocalDate end,
      Integer guests,
      Integer rooms,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    if (destination != null && destination.trim().length() > 100)
      throw BusinessException.invalid("Điểm đến tối đa 100 ký tự");
    int roomCount = criteria(start, end, guests, rooms, minPrice, maxPrice);
    var result =
        catalog.searchHotels(page, destination, start, end, guests, roomCount, minPrice, maxPrice);
    return PageResponse.of(
        result.items().stream()
            .map(
                h ->
                    new HotelSummary(
                        h.id(),
                        h.name(),
                        h.address(),
                        h.city(),
                        h.checkInTime(),
                        h.checkOutTime(),
                        h.roomTypeCount(),
                        h.matchingRoomTypes(),
                        h.minPrice(),
                        h.coverImage()))
            .toList(),
        page.page(),
        page.size(),
        result.totalItems());
  }

  public HotelDetail hotel(long id) {
    var h = catalog.hotel(id).orElseThrow(BusinessException::missing);
    return new HotelDetail(
        h.id(),
        h.name(),
        h.address(),
        h.city(),
        h.contactEmail(),
        h.phone(),
        h.latitude(),
        h.longitude(),
        h.timezone(),
        h.checkInTime(),
        h.checkOutTime(),
        h.cancellationPolicy(),
        h.roomTypeCount(),
        h.minPrice(),
        h.coverImage(),
        catalog.hotelAmenities(id));
  }

  public PageResponse<RoomTypeSummary> searchRoomTypes(
      long hotelId,
      PageQuery page,
      LocalDate start,
      LocalDate end,
      Integer guests,
      Integer rooms,
      BigDecimal minPrice,
      BigDecimal maxPrice) {
    int roomCount = criteria(start, end, guests, rooms, minPrice, maxPrice);
    if (!catalog.hotelExists(hotelId)) throw BusinessException.missing();
    var result =
        catalog.searchTypes(hotelId, page, start, end, guests, roomCount, minPrice, maxPrice);
    return PageResponse.of(
        result.items().stream()
            .map(
                t ->
                    new RoomTypeSummary(
                        t.id(),
                        t.hotelId(),
                        t.name(),
                        t.description(),
                        t.capacity(),
                        t.basePrice(),
                        t.totalRooms(),
                        t.availableRooms(),
                        t.coverImage(),
                        catalog.amenities(t.id())))
            .toList(),
        page.page(),
        page.size(),
        result.totalItems());
  }

  /** Inactive room types are reported as not found. */
  public RoomTypeDetail roomType(long id, LocalDate start, LocalDate end) {
    requireStay(start, end);
    var t = catalog.type(id, start, end).orElseThrow(BusinessException::missing);
    return new RoomTypeDetail(
        t.id(),
        t.hotelId(),
        t.hotelName(),
        t.name(),
        t.description(),
        t.capacity(),
        t.basePrice(),
        t.totalRooms(),
        t.availableRooms(),
        catalog.images(t.id()),
        catalog.amenities(t.id()));
  }

  public PageResponse<HotelCatalogRepository.Destination> destinations(PageQuery page) {
    return catalog.destinations(page);
  }
}
