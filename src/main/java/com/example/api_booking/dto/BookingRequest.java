package com.example.api_booking.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A customer books {@code rooms} rooms of one room type for {@code [checkIn, checkOut)}. The
 * server picks the physical rooms and computes every price; the client sends no amount.
 */
public record BookingRequest(
    @NotNull @Positive Long roomTypeId,
    @NotNull LocalDate checkIn,
    @NotNull LocalDate checkOut,
    @NotNull @Min(1) @Max(100) Integer guests,
    @NotNull @Min(1) @Max(10) Integer rooms,
    @Size(max = 20) List<@NotNull @Valid ServiceSelection> services,
    @Size(max = 500) String note) {

  public record ServiceSelection(
      @NotNull @Positive Long serviceId,
      @NotNull @DecimalMin("0.01") @DecimalMax("1000") @Digits(integer = 6, fraction = 2)
          BigDecimal quantity) {}

  public List<ServiceSelection> selectedServices() {
    return services == null ? List.of() : services;
  }
}
