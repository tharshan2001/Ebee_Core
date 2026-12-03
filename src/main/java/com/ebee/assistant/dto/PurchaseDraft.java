package com.ebee.assistant.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

public record PurchaseDraft(
        @NotNull(message = "Choose a supplier")
        UUID supplierId,

        @NotNull(message = "Choose a product")
        UUID productId,

        @NotNull(message = "Enter a quantity")
        @Positive(message = "Quantity must be more than 0")
        @Digits(integer = 9, fraction = 3, message = "Quantity is too large or has more than 3 decimals")
        BigDecimal quantity,

        @NotNull(message = "Enter a unit price")
        @Positive(message = "Unit price must be more than 0")
        @Digits(integer = 8, fraction = 2, message = "Unit price is too large or has more than 2 decimals")
        BigDecimal unitPrice) {
}
