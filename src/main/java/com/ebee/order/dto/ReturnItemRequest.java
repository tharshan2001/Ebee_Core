package com.ebee.order.dto;

import java.math.BigDecimal;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.util.UUID;

public record ReturnItemRequest(
    @NotNull(message = "Order item ID is required")
    UUID orderItemId,

    @NotNull(message = "Quantity is required")
    @Positive(message = "Quantity must be positive")
    @jakarta.validation.constraints.Digits(integer = 11, fraction = 3) BigDecimal quantity
) {}
