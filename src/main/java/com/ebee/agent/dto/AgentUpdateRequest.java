package com.ebee.agent.dto;

import com.ebee.common.util.PhoneUtils;
import com.ebee.agent.enums.AgentCommissionType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import org.springframework.web.multipart.MultipartFile;

@Data
public class AgentUpdateRequest {

    @NotBlank(message = "Agent code is required")
    private String agentCode;

    @Pattern(regexp = "^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String phoneNumber;

    @DecimalMin(value = "0", message = "Commission rate cannot be negative")
    @DecimalMax(value = "100", message = "Commission rate cannot be more than 100 percent")
    private java.math.BigDecimal commissionRate;

    private AgentCommissionType commissionType;

    @NotBlank(message = "Address line 1 is required")
    private String addressLine1;

    private String addressLine2;

    @NotBlank(message = "City is required")
    private String city;

    @Size(max = 20, message = "Postal code must not exceed 20 characters")
    private String postalCode;

    @NotBlank(message = "District is required")
    private String district;

    private String country;

    private String nicNumber;

    private MultipartFile nicDocument;

    private MultipartFile bankPassbookDocument;

    private String bankAccountNumber;

    private String bankName;

    private String bankBranch;

    /** In the stored form before it is checked, so +94 77... passes and an empty field means none. */
    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber == null || phoneNumber.isBlank() ? null : PhoneUtils.normalize(phoneNumber);
    }
}
