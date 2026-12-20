package com.ebee.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public record GiveDiscountRequest(
        @NotNull(message = "Discount amount is required")
        @Positive(message = "Discount amount must be positive")
        BigDecimal amount,

        @NotBlank(message = "A reason is required")
        String reason
) {
}
