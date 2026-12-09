package com.example.api_booking.dto;

import jakarta.validation.constraints.*;

/** Physical room of a room type; price and capacity come from the room type. */
public record RoomAdminRequest(
    @NotBlank @Size(max = 50) @Pattern(regexp = "[A-Za-z0-9._-]+") String code,
    @NotBlank @Size(max = 150) String name,
    @NotNull @Positive Long roomTypeId,
    @Min(-5) @Max(200) Integer floorNumber) {}
