package com.ebee.shop.dto;

import com.ebee.common.dto.GeoPoint;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class ShopRequests {

    /** Sri Lankan mobile numbers only: a code has to be able to reach it. */
    private static final String MOBILE = "^07\\d{8}$";

    public record SendCode(@NotBlank @Pattern(regexp = MOBILE, message = "Enter a mobile number, like 0771234567") String phone) {
    }

    public record VerifyCode(@NotBlank @Pattern(regexp = MOBILE, message = "Enter a mobile number, like 0771234567") String phone,
                             @NotBlank @Pattern(regexp = "^\\d{6}$", message = "The code is 6 digits") String code) {
    }

    public record Details(@NotBlank(message = "Name is required") @Size(max = 100) String name,
                          @NotBlank(message = "District is required") String district,
                          @NotBlank(message = "Address is required") @Size(max = 255) String address,
                          @Valid GeoPoint location) {
    }

    public record Line(@NotBlank String itemCode, @Min(1) @Max(20) int quantity) {
    }

    public record PlaceOrder(@Valid @jakarta.validation.constraints.NotNull Details details,
                             @NotEmpty(message = "Your cart is empty") @Size(max = 20) List<@Valid Line> items,
                             @Size(max = 30) String voucherCode) {
    }

    private ShopRequests() {
    }

    public record DeviceToken(@NotBlank @Size(max = 512) String fcmToken) {
    }
}
