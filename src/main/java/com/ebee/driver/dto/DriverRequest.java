package com.ebee.driver.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class DriverRequest {
    @NotBlank
    @Email
    private String email;

    @NotBlank
    private String firstName;

    @NotBlank
    private String lastName;

    /** Left out keeps the number; an empty one removes it. */
    @Pattern(regexp = "^$|^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String phoneNumber;

    private String licenseNumber;
}
