package com.ebee.purchase.dto;

import java.math.BigDecimal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record ReceiveOrderRequest(
        @NotEmpty List<@Valid ItemReceipt> items
) {
    /** Lot fields are optional, except expiryDate for products that track expiry. */
    public record ItemReceipt(
            @NotNull UUID itemId,
            @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal receivedQuantity,
            String lotNumber,
            java.time.LocalDate expiryDate,
            java.time.LocalDate manufacturedDate
    ) {
        public ItemReceipt(UUID itemId, BigDecimal receivedQuantity) {
            this(itemId, receivedQuantity, null, null, null);
        }
    }
}
