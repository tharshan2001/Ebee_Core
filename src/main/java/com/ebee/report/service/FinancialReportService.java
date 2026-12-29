package com.ebee.report.service;

import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.order.repository.OrderItemRepository;
import com.ebee.order.repository.OrderRepository;
import com.ebee.product.entity.Product;
import com.ebee.product.repository.ProductRepository;
import com.ebee.report.dto.CommissionLiabilityReport;
import com.ebee.report.dto.FinancialReport;
import com.ebee.report.dto.PeriodRange;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import com.ebee.common.util.DateUtils;
import com.ebee.common.util.NumberUtils;
import com.ebee.sales.projection.ProductSalesProjection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class FinancialReportService {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final CommissionRepository commissionRepository;
    private final com.ebee.commission.service.ReadyToPay readyToPay;
    private final ProductRepository productRepository;
    private final ExpenseRepository expenseRepository;
    private final com.ebee.adjustment.service.StockAdjustmentService stockAdjustmentService;

    public FinancialReport getProfitLoss(PeriodRange range) {
        LocalDateTime start = DateUtils.toStartDateTime(range.startDate());
        LocalDateTime end = DateUtils.toEndDateTime(range.endDate());

        BigDecimal revenue = orderRepository.sumRevenueByDateRange(start, end);

        // Use FIFO cost from order_items.costPrice (snapshots WAC at order time)
        BigDecimal costPrice = orderItemRepository.sumCostOfGoodsSold(start, end).setScale(2, RoundingMode.HALF_UP);
        long linesMissingCost = orderItemRepository.countLinesMissingCost(start, end);

        BigDecimal collectedRevenue = orderRepository.sumCollectedRevenueByDateRange(start, end);
        BigDecimal outstandingRevenue = orderRepository.sumOutstandingByDateRange(start, end);

        BigDecimal grossProfit = revenue.subtract(costPrice);
        BigDecimal grossMargin = revenue.compareTo(BigDecimal.ZERO) > 0
                ? grossProfit.divide(revenue, 4, RoundingMode.HALF_UP).multiply(BigDecimal.valueOf(100))
                : BigDecimal.ZERO;

        BigDecimal commissions = commissionRepository.sumCommissionLockedByDateRange(start, end);
        BigDecimal expenses = expenseRepository.sumApprovedByDateRange(range.startDate(), range.endDate());
        BigDecimal stockLosses = stockAdjustmentService.sumStockLosses(range.startDate(), range.endDate());
        BigDecimal netProfit = grossProfit.subtract(commissions).subtract(expenses).subtract(stockLosses);

        return FinancialReport.builder()
                .totalRevenue(revenue)
                .collectedRevenue(collectedRevenue)
                .outstandingRevenue(outstandingRevenue)
                .totalCostPrice(costPrice)
                .linesMissingCost(linesMissingCost)
                .grossProfit(grossProfit)
                .grossMargin(grossMargin.setScale(2, RoundingMode.HALF_UP))
                .totalCommissions(commissions)
                .totalExpenses(expenses)
                .stockLosses(stockLosses)
                .netProfit(netProfit)
                .period(range)
                .build();
    }

    public CommissionLiabilityReport getCommissionLiability() {
        BigDecimal approved = commissionRepository.sumCommissionAmountByStatus(CommissionStatus.APPROVED);
        BigDecimal processing = commissionRepository.sumCommissionAmountByStatus(CommissionStatus.PROCESSING);
        long approvedCount = commissionRepository.findByStatus(CommissionStatus.APPROVED).size();
        long processingCount = commissionRepository.findByStatus(CommissionStatus.PROCESSING).size();

        return CommissionLiabilityReport.builder()
                .totalUnpaid(approved.add(processing))
                .approvedAmount(approved)
                .processingAmount(processing)
                .readyToPay(readyToPay.amount(null))
                .approvedCount(approvedCount)
                .processingCount(processingCount)
                .processingAgents(commissionRepository.countAgentsByStatus(CommissionStatus.PROCESSING))
                .build();
    }

}
