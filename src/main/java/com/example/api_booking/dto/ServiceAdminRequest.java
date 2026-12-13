package com.example.api_booking.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** Extra service a hotel sells with a booking (breakfast, transfer…). */
public record ServiceAdminRequest(
    @NotNull @Positive Long hotelId,
    @NotBlank @Size(max = 120) String name,
    @Size(max = 2000) String description,
    @NotNull @DecimalMin("0") @Digits(integer = 10, fraction = 0) BigDecimal unitPrice,
    @NotBlank @Size(max = 30) String unit,
    @Size(max = 500) @Pattern(regexp = "https://\\S+") String imageUrl,
    boolean active) {}
