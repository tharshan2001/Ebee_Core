package com.ebee.purchase.dto;

import java.math.BigDecimal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.List;
import java.util.UUID;

public record ReceiveOrderRequest(
        @NotEmpty List<@Valid ItemReceipt> items
) {
    /**
     * Lot fields are optional, except expiryDate for products that track expiry. {@code newCostPrice} is the
     * cost price the admin approved for the product; null keeps the one it has.
     */
    public record ItemReceipt(
            @NotNull UUID itemId,
            @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal receivedQuantity,
            String lotNumber,
            java.time.LocalDate expiryDate,
            java.time.LocalDate manufacturedDate,
            @Positive(message = "Cost price must be positive") @Digits(integer = 8, fraction = 2) BigDecimal newCostPrice
    ) {
        public ItemReceipt(UUID itemId, BigDecimal receivedQuantity) {
            this(itemId, receivedQuantity, null, null, null, null);
        }

        public ItemReceipt(UUID itemId, BigDecimal receivedQuantity, String lotNumber,
                           java.time.LocalDate expiryDate, java.time.LocalDate manufacturedDate) {
            this(itemId, receivedQuantity, lotNumber, expiryDate, manufacturedDate, null);
        }
    }
}
