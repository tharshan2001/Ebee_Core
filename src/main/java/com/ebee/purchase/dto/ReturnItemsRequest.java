package com.ebee.purchase.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public record ReturnItemsRequest(
        @NotEmpty List<@Valid ItemReturn> items,
        String reason
) {
    public record ItemReturn(
            @NotNull UUID itemId,
            @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal returnQuantity
    ) {}
}
