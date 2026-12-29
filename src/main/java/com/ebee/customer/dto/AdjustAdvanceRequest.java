package com.ebee.customer.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;

public record AdjustAdvanceRequest(
        @NotNull(message = "Amount is required")
        BigDecimal amount,

        @NotNull(message = "Description is required")
        String description,

        /** How the money came in. Empty = an opening balance or a correction: no money moves. */
        com.ebee.order.enums.PaymentMethod paymentMethod,

        String chequeNumber,

        String proofFileUrl,

        /** Account the money went into; empty = the default for the payment method. */
        java.util.UUID accountId
) {
    public AdjustAdvanceRequest(BigDecimal amount, String description) {
        this(amount, description, null, null, null, null);
    }
}
