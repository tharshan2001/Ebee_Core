package com.ebee.purchase.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.util.UUID;

public record PurchaseOrderItemRequest(
        @NotNull(message = "Product ID is required")
        UUID productId,

        @NotNull(message = "Quantity is required")
        @Positive(message = "Quantity must be positive")
        @jakarta.validation.constraints.Digits(integer = 11, fraction = 3) BigDecimal quantity,

        @NotNull(message = "Unit price is required")
        @Positive(message = "Unit price must be positive")
        BigDecimal unitPrice,

        BigDecimal sellingPrice,

        /** Quantity that has already arrived, received as the order is created; null or 0 = order only. */
        @jakarta.validation.constraints.PositiveOrZero
        @jakarta.validation.constraints.Digits(integer = 11, fraction = 3) BigDecimal receiveNow,
        /** Batch details for what is received now (expiryDate is required for products that track expiry). */
        String lotNumber,
        java.time.LocalDate expiryDate,
        java.time.LocalDate manufacturedDate,
        /** For what is received now: the cost price the admin approved; null keeps the one the product has. */
        @Positive(message = "Cost price must be positive")
        @jakarta.validation.constraints.Digits(integer = 8, fraction = 2) BigDecimal newCostPrice
) {
    public PurchaseOrderItemRequest(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal sellingPrice) {
        this(productId, quantity, unitPrice, sellingPrice, null, null, null, null, null);
    }

    public PurchaseOrderItemRequest(UUID productId, BigDecimal quantity, BigDecimal unitPrice, BigDecimal sellingPrice,
                                    BigDecimal receiveNow, String lotNumber, java.time.LocalDate expiryDate,
                                    java.time.LocalDate manufacturedDate) {
        this(productId, quantity, unitPrice, sellingPrice, receiveNow, lotNumber, expiryDate, manufacturedDate, null);
    }
}
