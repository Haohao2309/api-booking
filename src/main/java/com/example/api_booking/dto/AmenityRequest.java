package com.example.api_booking.dto;

import jakarta.validation.constraints.*;

public record AmenityRequest(
    @NotBlank @Size(max = 100) String name, @Size(max = 255) String icon, boolean active) {}
