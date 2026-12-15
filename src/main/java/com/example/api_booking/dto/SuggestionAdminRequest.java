package com.example.api_booking.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;

/** Place near a hotel shown to guests (sights, food, shopping). */
public record SuggestionAdminRequest(
    @NotNull @Positive Long hotelId,
    @NotBlank @Size(max = 150) String name,
    @NotBlank @Size(max = 50) String category,
    @Size(max = 2000) String description,
    @Size(max = 255) String address,
    @DecimalMin("-90") @DecimalMax("90") BigDecimal latitude,
    @DecimalMin("-180") @DecimalMax("180") BigDecimal longitude,
    @Size(max = 500) @Pattern(regexp = "https://\\S+") String imageUrl,
    boolean active) {}
