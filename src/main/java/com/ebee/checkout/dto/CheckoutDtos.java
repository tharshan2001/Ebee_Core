package com.ebee.checkout.dto;

import com.ebee.common.enums.DiscountType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public final class CheckoutDtos {

    public record Rate(String district, BigDecimal fee, Integer minDays, Integer maxDays) {
    }

    public record RateUpdate(@NotNull @DecimalMin("0") BigDecimal fee, @Min(0) Integer minDays, @Min(0) Integer maxDays) {
    }

    public record VoucherRequest(
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9]{3,30}$", message = "A code is 3 to 30 letters or numbers") String code,
            @NotNull DiscountType discountType,
            @NotNull @DecimalMin(value = "0.01", message = "The discount must be more than 0") BigDecimal discountValue,
            @DecimalMin("0") BigDecimal minOrder,
            @Min(1) Integer maxUses,
            LocalDateTime startsAt,
            LocalDateTime endsAt,
            Boolean active) {
    }

    public record VoucherResponse(UUID id, String code, DiscountType discountType, BigDecimal discountValue,
                                  BigDecimal minOrder, Integer maxUses, LocalDateTime startsAt, LocalDateTime endsAt,
                                  boolean active, long uses) {
    }

    private CheckoutDtos() {
    }
}
