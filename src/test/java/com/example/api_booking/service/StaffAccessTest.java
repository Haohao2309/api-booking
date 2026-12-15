package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.api_booking.repository.StaffHotelRepository;
import com.example.api_booking.repository.UserRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StaffAccessTest {
  @Mock UserService users;
  @Mock UserRepository userRows;
  @Mock StaffHotelRepository staffHotels;
  @InjectMocks StaffAccess access;

  private void signedIn(long id, String role) {
    when(users.current()).thenReturn(user(id, role));
    when(userRows.roles(id)).thenReturn(List.of(role));
  }

  @Test
  void require_admin_coversEveryHotel() {
    signedIn(1, "ADMIN");
    var scope = access.require();
    assertThat(scope.admin()).isTrue();
    assertThat(scope.covers(99L)).isTrue();
    verifyNoInteractions(staffHotels);
  }

  @Test
  void require_receptionist_coversOnlyAssignedHotels() {
    signedIn(2, "RECEPTIONIST");
    when(staffHotels.hotelIds(2)).thenReturn(Set.of(10L));
    var scope = access.require();
    assertThat(scope.covers(10L)).isTrue();
    assertThat(scope.covers(11L)).isFalse();
    assertThat(scope.covers(null)).isFalse();
  }

  @Test
  void require_receptionistWithoutHotels_coversNothing() {
    signedIn(2, "RECEPTIONIST");
    when(staffHotels.hotelIds(2)).thenReturn(Set.of());
    var scope = access.require();
    assertThat(scope.admin()).isFalse();
    assertThat(scope.covers(10L)).isFalse();
  }

  @Test
  void require_customer_isRefused() {
    signedIn(3, "CUSTOMER");
    refused(403, "ACCESS_DENIED", access::require);
  }

  @Test
  void check_hotelOutsideTheScope_looksLikeItDoesNotExist() {
    signedIn(2, "RECEPTIONIST");
    when(staffHotels.hotelIds(2)).thenReturn(Set.of(10L));
    var scope = access.require();
    refused(404, "ROOM_NOT_FOUND", () -> access.check(scope, 11L, HousekeepingService::missing));
    assertThatCode(() -> access.check(scope, 10L, HousekeepingService::missing)).doesNotThrowAnyException();
  }
}
