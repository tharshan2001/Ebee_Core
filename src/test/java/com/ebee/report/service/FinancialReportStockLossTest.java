package com.ebee.report.service;

import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.order.repository.OrderItemRepository;
import com.ebee.order.repository.OrderRepository;
import com.ebee.product.repository.ProductRepository;
import com.ebee.report.dto.FinancialReport;
import com.ebee.report.dto.PeriodRange;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Damaged and lost stock is a cost of the period: it must reduce net profit. */
class FinancialReportStockLossTest {

    @Test
    void stockLossesReduceNetProfit() {
        OrderRepository orders = mock(OrderRepository.class);
        OrderItemRepository items = mock(OrderItemRepository.class);
        CommissionRepository commissions = mock(CommissionRepository.class);
        ExpenseRepository expenses = mock(ExpenseRepository.class);
        StockAdjustmentService adjustments = mock(StockAdjustmentService.class);

        when(orders.sumRevenueByDateRange(any(), any())).thenReturn(new BigDecimal("10000"));
        when(orders.sumCollectedRevenueByDateRange(any(), any())).thenReturn(BigDecimal.ZERO);
        when(orders.sumOutstandingByDateRange(any(), any())).thenReturn(BigDecimal.ZERO);
        when(items.sumCostOfGoodsSold(any(), any())).thenReturn(new BigDecimal("6000"));
        when(commissions.sumCommissionLockedByDateRange(any(), any())).thenReturn(new BigDecimal("500"));
        when(expenses.sumApprovedByDateRange(any(), any())).thenReturn(new BigDecimal("1000"));
        LocalDate from = LocalDate.of(2026, 12, 1);
        LocalDate to = LocalDate.of(2026, 12, 31);
        when(adjustments.sumStockLosses(from, to)).thenReturn(new BigDecimal("800"));

        FinancialReportService service = new FinancialReportService(orders, items, commissions, new com.ebee.commission.service.ReadyToPay(commissions),
                mock(ProductRepository.class), expenses, adjustments);
        FinancialReport report = service.getProfitLoss(new PeriodRange(from, to));

        assertThat(report.getStockLosses()).isEqualByComparingTo("800");
        // 10000 - 6000 - 500 - 1000 - 800
        assertThat(report.getNetProfit()).isEqualByComparingTo("1700");
    }
}
