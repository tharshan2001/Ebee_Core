package com.ebee.driver.dto;

import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class DriverProfileRequest {
    /** Left out keeps the name; an empty one is refused. */
    @Pattern(regexp = "(?s).*\\S.*", message = "First name is required")
    private String firstName;

    @Pattern(regexp = "(?s).*\\S.*", message = "Last name is required")
    private String lastName;

    @Pattern(regexp = "^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String phoneNumber;

    private String licenseNumber;
}
