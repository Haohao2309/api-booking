package com.example.api_booking.service;

import static com.example.api_booking.service.Fixtures.refused;
import static com.example.api_booking.service.Fixtures.user;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.AccountAdminRepository;
import com.example.api_booking.repository.AccountAdminRepository.Account;
import com.example.api_booking.repository.StaffHotelRepository;
import com.example.api_booking.repository.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class AccountAdminServiceTest {
  private static final long ME = 1;
  private static final long TARGET = 2;

  @Mock AccountAdminRepository accounts;
  @Mock UserRepository userRows;
  @Mock UserService users;
  @Mock StaffHotelRepository staffHotels;
  @InjectMocks AccountAdminService service;

  @BeforeEach
  void signedInAsAdmin() {
    lenient().when(users.require("ADMIN")).thenReturn(user(ME, "ADMIN"));
  }

  private void target(String role, boolean enabled) {
    when(accounts.find(TARGET))
        .thenReturn(
            Optional.of(new Account(TARGET, "t@example.test", "Đích", null, role, enabled, Instant.EPOCH, null)));
  }

  @Test
  void setRole_newRole_isSavedAndAudited() {
    target("CUSTOMER", true);
    service.setRole(TARGET, "RECEPTIONIST");
    verify(accounts).setRole(TARGET, "RECEPTIONIST");
    verify(userRows).audit(ME, "ACCOUNT_ROLE_RECEPTIONIST", TARGET);
  }

  @Test
  void setRole_sameRole_changesNothing() {
    target("CUSTOMER", true);
    service.setRole(TARGET, "CUSTOMER");
    verify(accounts, never()).setRole(anyLong(), anyString());
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", "admin", "OWNER"})
  void setRole_unknownRole_isRefused(String role) {
    refused(400, "INVALID_REQUEST", () -> service.setRole(TARGET, role));
    verify(accounts, never()).setRole(anyLong(), any());
  }

  @Test
  void setRole_ownAccount_isRefused() {
    refused(409, "STATE_CONFLICT", () -> service.setRole(ME, "CUSTOMER"));
    verify(accounts, never()).setRole(anyLong(), anyString());
  }

  @Test
  void setRole_lastAdmin_isRefused() {
    target("ADMIN", true);
    when(accounts.otherEnabledAdmins(TARGET)).thenReturn(0L);
    refused(409, "STATE_CONFLICT", () -> service.setRole(TARGET, "CUSTOMER"));
    verify(accounts, never()).setRole(anyLong(), anyString());
  }

  @Test
  void setRole_withoutAdminRole_touchesNothing() {
    when(users.require("ADMIN")).thenThrow(new BusinessException(403, "ACCESS_DENIED", "x"));
    refused(403, "ACCESS_DENIED", () -> service.setRole(TARGET, "ADMIN"));
    verify(accounts, never()).setRole(anyLong(), anyString());
  }

  @Test
  void setEnabled_lastAdmin_cannotBeLocked() {
    target("ADMIN", true);
    when(accounts.otherEnabledAdmins(TARGET)).thenReturn(0L);
    refused(409, "STATE_CONFLICT", () -> service.setEnabled(TARGET, false));
    verify(userRows, never()).enabled(anyLong(), anyBoolean());
  }

  @Test
  void setEnabled_lockCustomer_isSavedAndAudited() {
    target("CUSTOMER", true);
    service.setEnabled(TARGET, false);
    verify(userRows).enabled(TARGET, false);
    verify(userRows).audit(ME, "ACCOUNT_LOCKED", TARGET);
  }

  @Test
  void setHotels_customerAccount_isRefused() {
    target("CUSTOMER", true);
    refused(409, "STATE_CONFLICT", () -> service.setHotels(TARGET, List.of(5L)));
    verify(staffHotels, never()).replace(anyLong(), any());
  }

  @Test
  void setHotels_unknownHotel_isRefused() {
    target("RECEPTIONIST", true);
    when(staffHotels.existing(Set.of(5L, 6L))).thenReturn(1L);
    refused(400, "INVALID_REQUEST", () -> service.setHotels(TARGET, List.of(5L, 6L)));
    verify(staffHotels, never()).replace(anyLong(), any());
  }

  @Test
  void setHotels_repeatedIds_areSavedOnce() {
    target("RECEPTIONIST", true);
    when(staffHotels.existing(Set.of(5L))).thenReturn(1L);
    service.setHotels(TARGET, List.of(5L, 5L));
    verify(staffHotels).replace(TARGET, Set.of(5L));
  }

  @Test
  void hotels_unknownAccount_isNotFound() {
    when(accounts.find(TARGET)).thenReturn(Optional.empty());
    refused(404, "ACCOUNT_NOT_FOUND", () -> service.hotels(TARGET));
  }
}
