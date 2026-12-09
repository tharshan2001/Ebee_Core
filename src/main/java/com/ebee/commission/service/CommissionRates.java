package com.ebee.commission.service;

import java.math.BigDecimal;

/** A commission rate is a percentage of the sale: 0 to 100. */
public final class CommissionRates {

    private static final BigDecimal MAX = BigDecimal.valueOf(100);

    private CommissionRates() {
    }

    public static BigDecimal require(BigDecimal rate) {
        if (rate == null || rate.signum() < 0 || rate.compareTo(MAX) > 0) {
            throw new IllegalArgumentException("Commission rate must be between 0 and 100 percent (got " + rate + ")");
        }
        return rate;
    }
}
