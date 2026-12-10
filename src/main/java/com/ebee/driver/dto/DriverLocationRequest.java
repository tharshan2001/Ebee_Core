package com.ebee.driver.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

public record DriverLocationRequest(
    @NotNull @Min(-90) @Max(90) Double latitude,
    @NotNull @Min(-180) @Max(180) Double longitude,
    @Min(0) Float accuracy,
    @Min(0) @Max(360) Float bearing,
    @Min(-50) Float speed,
    // How long the phone has held this point. A duration, so a wrong phone clock does not matter.
    @Min(0) Long ageSeconds
) {}
