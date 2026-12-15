package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.api_booking.dto.HotelRequest;
import com.example.api_booking.dto.RoomAdminRequest;
import com.example.api_booking.dto.RoomTypeRequest;
import com.example.api_booking.repository.CatalogAdminRepository;
import com.example.api_booking.repository.CatalogAdminRepository.AdminRoom;
import com.example.api_booking.repository.CatalogAdminRepository.RoomType;
import com.example.api_booking.repository.UserRepository;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class CatalogAdminServiceTest {
  private static final long ROOM = 7;
  private static final BigDecimal PRICE = new BigDecimal("700000");

  @Mock CatalogAdminRepository catalog;
  @Mock UserService users;
  @Mock UserRepository userRows;
  @InjectMocks CatalogAdminService service;

  @BeforeEach
  void signedInAsAdmin() {
    lenient().when(users.require("ADMIN")).thenReturn(user(1, "ADMIN"));
  }

  private static HotelRequest hotel(String timezone, String latitude, String longitude) {
    return new HotelRequest(
        "An Hòa", "1 Phố Huế", "Hà Nội", "an@example.test", "0901234567",
        latitude == null ? null : new BigDecimal(latitude),
        longitude == null ? null : new BigDecimal(longitude),
        timezone, LocalTime.of(14, 0), LocalTime.NOON, "FULL_REFUND_24H_V1");
  }

  private static RoomType type(long id, long hotel, boolean active) {
    return new RoomType(id, hotel, "An Hòa", "Deluxe", null, 2, PRICE, active, 1, 0);
  }

  private static AdminRoom room(long type, long upcoming) {
    return new AdminRoom(ROOM, "P-101", "Phòng 101", type, "Deluxe", 10L, "An Hòa", 1, false, upcoming, 0);
  }

  @ParameterizedTest
  @CsvSource(
      nullValues = "-",
      value = {"Hanoi/VN, -, -", "Asia/Ho_Chi_Minh, 21.0, -", "Asia/Ho_Chi_Minh, -, 105.8"})
  void createHotel_wrongTimezoneOrHalfCoordinates_isRefused(String zone, String lat, String lng) {
    refused(400, "INVALID_REQUEST", () -> service.createHotel(hotel(zone, lat, lng)));
    verify(catalog, never()).createHotel(any());
  }

  @Test
  void updateHotel_staleVersion_isAConflict() {
    var request = hotel("Asia/Ho_Chi_Minh", null, null);
    when(catalog.hotel(5)).thenReturn(Optional.of(org.mockito.Mockito.mock(CatalogAdminRepository.Hotel.class)));
    when(catalog.updateHotel(5, 3, request)).thenReturn(false);
    refused(409, "VERSION_CONFLICT", () -> service.updateHotel(5, 3, request));
    verify(userRows, never()).audit(anyLong(), any(), anyLong());
  }

  @Test
  void createRoomType_unknownHotel_isRefused() {
    when(catalog.hotel(10)).thenReturn(Optional.empty());
    var request = new RoomTypeRequest(10, "Deluxe", null, 2, PRICE, true);
    refused(400, "INVALID_REQUEST", () -> service.createRoomType(request));
    verify(catalog, never()).createRoomType(any());
  }

  @Test
  void updateRoomType_otherHotel_isRefused() {
    when(catalog.roomType(3)).thenReturn(Optional.of(type(3, 10, true)));
    var request = new RoomTypeRequest(11, "Deluxe", null, 2, PRICE, true);
    refused(400, "INVALID_REQUEST", () -> service.updateRoomType(3, 0, request));
    verify(catalog, never()).updateRoomType(anyLong(), anyLong(), any());
  }

  @Test
  void createRoom_retiredType_isRefused() {
    when(catalog.roomType(3)).thenReturn(Optional.of(type(3, 10, false)));
    refused(400, "INVALID_REQUEST", () -> service.createRoom(new RoomAdminRequest("P-1", "Phòng 1", 3L, 1)));
    verify(catalog, never()).createRoom(any(), any());
  }

  @Test
  void updateRoom_newTypeWithUpcomingBookings_isRefused() {
    when(catalog.room(eq(ROOM), any())).thenReturn(Optional.of(room(3, 2)));
    when(catalog.roomType(4)).thenReturn(Optional.of(type(4, 10, true)));
    var request = new RoomAdminRequest("P-101", "Phòng 101", 4L, 1);
    refused(409, "STATE_CONFLICT", () -> service.updateRoom(ROOM, 0, request));
    verify(catalog, never()).updateRoom(anyLong(), anyLong(), any(), any());
  }

  @Test
  void updateRoom_sameTypeWithUpcomingBookings_isSaved() {
    var type = type(3, 10, false);
    var request = new RoomAdminRequest("P-102", "Phòng 102", 3L, 1);
    when(catalog.room(eq(ROOM), any())).thenReturn(Optional.of(room(3, 2)));
    when(catalog.roomType(3)).thenReturn(Optional.of(type));
    when(catalog.updateRoom(ROOM, 0, request, type)).thenReturn(true);
    service.updateRoom(ROOM, 0, request);
    verify(userRows).audit(1, "ROOM_UPDATED", ROOM);
  }

  @Test
  void lockRoom_alreadyLocked_isAConflict() {
    when(catalog.room(eq(ROOM), any())).thenReturn(Optional.of(room(3, 0)));
    when(catalog.lockRoom(ROOM, true)).thenReturn(false);
    refused(409, "STATE_CONFLICT", () -> service.lockRoom(ROOM, true));
  }

  @Test
  void room_unknownId_isNotFound() {
    when(catalog.room(eq(ROOM), any())).thenReturn(Optional.empty());
    refused(404, "ROOM_NOT_FOUND", () -> service.room(ROOM));
  }

  @Test
  void text_trimsAndLimitsTheSearch() {
    assertThat(CatalogAdminService.text(null)).isNull();
    assertThat(CatalogAdminService.text("  ")).isNull();
    assertThat(CatalogAdminService.text(" an hòa ")).isEqualTo("an hòa");
    assertThat(CatalogAdminService.text("a".repeat(150))).hasSize(150);
    refused(400, "INVALID_REQUEST", () -> CatalogAdminService.text("a".repeat(151)));
  }
}
