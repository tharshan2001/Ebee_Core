package com.ebee.order.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UndoDiscountRequest(
        @NotBlank(message = "A reason is required") @Size(max = 500) String reason) {}
