package com.ebee.customer.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class CustomerRequest {

    @NotBlank(message = "First name is required")
    @jakarta.validation.constraints.Size(max = 100, message = "First name can have at most 100 characters")
    private String firstName;

    /** Optional; null leaves it unchanged on update, "" removes it. */
    @jakarta.validation.constraints.Size(max = 100, message = "Last name can have at most 100 characters")
    private String lastName;

    @NotBlank(message = "Phone is required")
    @Pattern(regexp = "^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String phoneNumber;

    /** Optional; null leaves it unchanged on update, "" removes it. */
    @Pattern(regexp = "^$|^0\\d{9}$", message = "Phone 2 must be 10 digits starting with 0")
    private String phoneNumber2;

    @Email(message = "Invalid email format")
    private String email;

    private Boolean clearEmail;

    @jakarta.validation.constraints.Size(max = 50, message = "Book number can have at most 50 characters")
    private String bookNo;

    private String vatNumber;

    @Valid
    @jakarta.validation.constraints.NotNull(message = "Address is required")
    private AddressRequest address;
}
