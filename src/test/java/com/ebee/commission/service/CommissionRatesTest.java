package com.ebee.commission.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CommissionRatesTest {

    @Test
    void zeroToOneHundredPercentIsAccepted() {
        assertThat(CommissionRates.require(BigDecimal.ZERO)).isEqualByComparingTo("0");
        assertThat(CommissionRates.require(new BigDecimal("2.50"))).isEqualByComparingTo("2.50");
        assertThat(CommissionRates.require(new BigDecimal("100"))).isEqualByComparingTo("100");
    }

    @Test
    void negativeOverOneHundredAndMissingAreRejected() {
        assertThatThrownBy(() -> CommissionRates.require(new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CommissionRates.require(new BigDecimal("150"))).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("between 0 and 100");
        assertThatThrownBy(() -> CommissionRates.require(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
