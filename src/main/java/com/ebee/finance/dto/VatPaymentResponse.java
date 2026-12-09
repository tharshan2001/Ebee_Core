package com.ebee.finance.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record VatPaymentResponse(UUID id, LocalDate date, BigDecimal amount, BigDecimal vatDueAfter) {
}
