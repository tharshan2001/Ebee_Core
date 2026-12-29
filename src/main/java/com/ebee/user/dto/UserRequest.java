package com.ebee.user.dto;

import com.ebee.common.util.PasswordRules;
import com.ebee.user.enums.RoleType;
import com.ebee.user.enums.UserStatus;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

@Data
public class UserRequest {

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    private String email;

    @Pattern(regexp = PasswordRules.OPTIONAL, message = PasswordRules.MESSAGE)
    private String password;

    @NotBlank(message = "First name is required")
    private String firstName;

    @NotBlank(message = "Last name is required")
    private String lastName;

    @Pattern(regexp = "^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String phoneNumber;

    @NotNull(message = "Role is required")
    private RoleType role;

    private UserStatus status;
}
