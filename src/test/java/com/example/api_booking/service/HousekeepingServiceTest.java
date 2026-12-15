package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.api_booking.common.api.PageQuery;
import com.example.api_booking.repository.RoomOpsRepository;
import com.example.api_booking.repository.StaffHotelRepository;
import com.example.api_booking.repository.UserRepository;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Uses the real StaffAccess, so the hotel rule itself is checked and not only the call to it. */
class HousekeepingServiceTest {
  private static final long DESK = 2;
  private static final long ROOM = 7;

  private final RoomOpsRepository rooms = mock(RoomOpsRepository.class);
  private final UserRepository userRows = mock(UserRepository.class);
  private final UserService users = mock(UserService.class);
  private final StaffHotelRepository staffHotels = mock(StaffHotelRepository.class);
  private final HousekeepingService service =
      new HousekeepingService(rooms, new StaffAccess(users, userRows, staffHotels), userRows);

  @BeforeEach
  void receptionistOfHotelTen() {
    when(users.current()).thenReturn(user(DESK, "RECEPTIONIST"));
    when(userRows.roles(DESK)).thenReturn(List.of("RECEPTIONIST"));
    when(staffHotels.hotelIds(DESK)).thenReturn(Set.of(10L));
    lenient().when(rooms.hotelOfRoom(ROOM)).thenReturn(Optional.of(10L));
  }

  @ParameterizedTest
  @ValueSource(strings = {"CLEAN", "DIRTY", "CLEANING"})
  void update_knownStatus_isSavedAndAudited(String status) {
    service.update(ROOM, status, " thay khăn ");
    verify(rooms).setHousekeeping(ROOM, status, "thay khăn");
    verify(userRows).audit(DESK, "ROOM_" + status, ROOM);
  }

  @Test
  void update_blankNote_isStoredAsNone() {
    service.update(ROOM, "CLEAN", "   ");
    verify(rooms).setHousekeeping(ROOM, "CLEAN", null);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "clean", "LOCKED"})
  void update_unknownStatus_isRefused(String status) {
    refused(400, "INVALID_REQUEST", () -> service.update(ROOM, status, null));
    verify(rooms, never()).setHousekeeping(anyLong(), any(), any());
  }

  @Test
  void update_roomOfAnotherHotel_isNotFoundAndUnchanged() {
    when(rooms.hotelOfRoom(ROOM)).thenReturn(Optional.of(11L));
    refused(404, "ROOM_NOT_FOUND", () -> service.update(ROOM, "CLEAN", null));
    verify(rooms, never()).setHousekeeping(anyLong(), any(), any());
  }

  @ParameterizedTest
  @CsvSource({"50, true", "51, false"})
  void board_searchTextLength(int length, boolean accepted) {
    var page = PageQuery.of(0, 20, "id,asc", "id");
    String text = "a".repeat(length);
    if (!accepted) {
      refused(400, "INVALID_REQUEST", () -> service.board(page, null, null, text));
      return;
    }
    service.board(page, null, null, text);
    verify(rooms).board(any(), any(), any(), any(), org.mockito.ArgumentMatchers.eq(text), any());
  }

  @Test
  void board_unknownStatus_isRefused() {
    var page = PageQuery.of(0, 20, "id,asc", "id");
    refused(400, "INVALID_REQUEST", () -> service.board(page, null, "BROKEN", null));
  }
}
