package com.ebee.order.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;

public record BounceChequeRequest(
        @NotNull(message = "Say which day the cheque came back") LocalDate date,
        /** What the bank took for it; empty when nothing. */
        @PositiveOrZero(message = "The bank charge can't be negative")
        @Digits(integer = 10, fraction = 2, message = "The bank charge can have 2 decimals at most") BigDecimal bankCharge
) {}
