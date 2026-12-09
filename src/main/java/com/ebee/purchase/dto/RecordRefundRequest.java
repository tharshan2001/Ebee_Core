package com.ebee.purchase.dto;

import com.ebee.purchase.enums.PurchasePaymentMethod;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.UUID;

/** Money a supplier gave back against a purchase order. */
public record RecordRefundRequest(
        @NotNull(message = "Amount is required")
        @Positive(message = "Amount must be positive")
        BigDecimal amount,
        @NotNull(message = "Payment method is required")
        PurchasePaymentMethod paymentMethod,
        /** Bank/cash account the money went into; null = default account for the payment method. */
        UUID accountId
) {}
