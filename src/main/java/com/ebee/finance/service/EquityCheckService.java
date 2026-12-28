package com.ebee.finance.service;

import com.ebee.accounting.repository.CustomerLedgerRepository;
import com.ebee.accounting.repository.SupplierLedgerRepository;
import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.customer.repository.CustomerAdvanceTransactionRepository;
import com.ebee.finance.dto.BalanceSheet;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.report.dto.PeriodRange;
import com.ebee.report.service.FinancialReportService;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.stock.repository.StockRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;

/**
 * Works out what equity should be without looking at assets or debts: money the owner put in, opening
 * balances, and the profit reported since the start. A difference from assets − liabilities means
 * something reached one part of the books and not another (a payment with no account to go into, say).
 */
@Service
public class EquityCheckService {

    /** Before any record in the system. */
    private static final LocalDate START = LocalDate.of(2000, 1, 1);

    private final AccountTransactionRepository transactions;
    private final CustomerLedgerRepository customerLedger;
    private final SupplierLedgerRepository supplierLedger;
    private final CustomerAdvanceTransactionRepository advances;
    private final StockRepository stock;
    private final StockAdjustmentService adjustments;
    private final FinancialReportService reports;

    public EquityCheckService(AccountTransactionRepository transactions, CustomerLedgerRepository customerLedger,
                              SupplierLedgerRepository supplierLedger, CustomerAdvanceTransactionRepository advances,
                              StockRepository stock, StockAdjustmentService adjustments, FinancialReportService reports) {
        this.transactions = transactions;
        this.customerLedger = customerLedger;
        this.supplierLedger = supplierLedger;
        this.advances = advances;
        this.stock = stock;
        this.adjustments = adjustments;
        this.reports = reports;
    }

    @Transactional(readOnly = true)
    public BalanceSheet.EquityCheck check(LocalDate today, BigDecimal equity) {
        BigDecimal ownerMoney = transactions.sumOwnerMoney(today);

        BigDecimal opening = customerLedger.sumManualAdjustments()
                .subtract(supplierLedger.sumOpeningAndManual())
                .subtract(advances.sumManualAdjustments())
                .add(stock.valueMoved(List.of(StockMovementType.OPENING, StockMovementType.IN)));

        var profit = reports.getProfitLoss(new PeriodRange(START, today));

        // Count corrections and labour added to made goods change stock without passing through profit.
        // Losses already in the profit are put back, or they would count twice.
        BigDecimal corrections = stock.valueMoved(List.of(StockMovementType.ADJUSTMENT, StockMovementType.DAMAGE,
                        StockMovementType.EXPIRED, StockMovementType.PRODUCTION_IN, StockMovementType.PRODUCTION_OUT))
                .add(profit.getStockLosses())
                .add(adjustments.sumRecovered(START, today));

        BigDecimal o = money(opening);
        BigDecimal c = money(corrections);
        BigDecimal p = money(profit.getNetProfit());
        BigDecimal expected = money(ownerMoney).add(o).add(p).add(c);
        return new BalanceSheet.EquityCheck(money(ownerMoney), o, p, c, expected, money(equity).subtract(expected));
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
