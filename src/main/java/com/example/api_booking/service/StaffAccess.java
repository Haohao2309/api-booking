package com.example.api_booking.service;

import com.example.api_booking.common.exception.BusinessException;
import com.example.api_booking.repository.StaffHotelRepository;
import com.example.api_booking.repository.UserRepository;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Staff scope. ADMIN works on every hotel; a RECEPTIONIST only on the hotels an admin assigned.
 * Records of other hotels behave as if they did not exist (404), like other people's bookings.
 */
@Component
public class StaffAccess {
  private final UserService users;
  private final UserRepository userRows;
  private final StaffHotelRepository staffHotels;

  public StaffAccess(UserService users, UserRepository userRows, StaffHotelRepository staffHotels) {
    this.users = users;
    this.userRows = userRows;
    this.staffHotels = staffHotels;
  }

  /** The signed-in staff member and the hotels they may work on (null = every hotel). */
  public record Scope(UserRepository.UserRow user, Set<Long> hotels) {
    public boolean covers(Long hotel) {
      return hotels == null || (hotel != null && hotels.contains(hotel));
    }

    public boolean admin() {
      return hotels == null;
    }
  }

  public Scope require() {
    var actor = users.current();
    return scope(actor).orElseThrow(() -> new BusinessException(403, "ACCESS_DENIED", "Không có quyền thực hiện"));
  }

  /** Empty when the user is not staff. */
  public java.util.Optional<Scope> scope(UserRepository.UserRow actor) {
    var roles = userRows.roles(actor.id());
    if (roles.contains("ADMIN")) return java.util.Optional.of(new Scope(actor, null));
    if (roles.contains("RECEPTIONIST")) return java.util.Optional.of(new Scope(actor, staffHotels.hotelIds(actor.id())));
    return java.util.Optional.empty();
  }

  /** Refuses a hotel outside the scope; {@code missing} is the 404 the caller would use. */
  public void check(Scope scope, Long hotel, java.util.function.Supplier<BusinessException> missing) {
    if (!scope.covers(hotel)) throw missing.get();
  }
}
