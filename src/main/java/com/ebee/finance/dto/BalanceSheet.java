package com.ebee.finance.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Assets − liabilities = equity. Stock is what was on hand that day at its batch cost, goods in transit
 * between locations included. {@code stockValuedAtCurrentCost} is true when stock moved after the date
 * without a recorded cost (movements from before costs were kept), which makes the figure an estimate.
 * {@code equityCheck} is only given for today: later cancellations change the profit of past dates.
 */
public record BalanceSheet(
        LocalDate asOf,
        List<Line> cashAndBank,
        BigDecimal totalCashAndBank,
        BigDecimal customerReceivables,
        BigDecimal stockAtCost,
        BigDecimal agentClawbacksReceivable,
        BigDecimal supplierAdvances,
        BigDecimal vatRefundable,
        BigDecimal totalAssets,
        BigDecimal supplierPayables,
        BigDecimal commissionPayable,
        BigDecimal customerAdvances,
        BigDecimal customerCredits,
        BigDecimal vatPayable,
        BigDecimal totalLiabilities,
        BigDecimal equity,
        boolean stockValuedAtCurrentCost,
        EquityCheck equityCheck) {

    /**
     * Equity worked out from the other side of the books. {@code difference} is equity on the sheet less
     * {@code expected}; anything but zero means the books disagree.
     */
    public record EquityCheck(BigDecimal ownerMoney, BigDecimal openingBalances, BigDecimal profit,
                              BigDecimal stockCorrections, BigDecimal expected, BigDecimal difference) {
    }

    public record Line(String name, BigDecimal amount) {
    }
}
