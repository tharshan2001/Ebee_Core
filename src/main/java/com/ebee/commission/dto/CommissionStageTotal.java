package com.ebee.commission.dto;

import com.ebee.commission.enums.CommissionStatus;

import java.math.BigDecimal;

/**
 * Every commission at one stage. {@code toPay} is what would leave the account: for the ones ready to pay,
 * what each agent owes from returned orders comes off first.
 */
public record CommissionStageTotal(CommissionStatus status, long count, BigDecimal amount, BigDecimal toPay) {
}
