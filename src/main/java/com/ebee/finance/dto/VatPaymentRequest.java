package com.ebee.finance.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.UUID;

/** VAT paid to the tax authority, from one of the business's accounts. */
public record VatPaymentRequest(
        @NotNull @Positive BigDecimal amount,
        @NotNull UUID accountId,
        @Size(max = 100) String reference) {
}
