package com.ebee.accounting.service;

import com.ebee.accounting.entity.ProfitCorrection;
import com.ebee.accounting.entity.ProfitCorrection.Kind;
import com.ebee.accounting.repository.ProfitCorrectionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Keeps the profit of a closed month as it was. The reports add up orders, commissions and expenses
 * as they are now, so cancelling one takes it out of the month it belongs to. When that month is
 * closed, the amount is put back there and taken off today instead.
 */
@Service
public class ProfitCorrectionService {

    private final ProfitCorrectionRepository corrections;
    private final AccountingPeriodService periods;

    public ProfitCorrectionService(ProfitCorrectionRepository corrections, AccountingPeriodService periods) {
        this.corrections = corrections;
        this.periods = periods;
    }

    /** An order's sale or cost dated {@code at} no longer counts in the reports. */
    @Transactional
    public void orderDropped(Kind kind, UUID orderId, LocalDateTime at, BigDecimal amount) {
        book(kind, at, amount, amount, null, orderId, orderId);
    }

    /**
     * A commission earned {@code at} went down.
     *
     * @param dropped what the reports stop counting in the month it was earned
     * @param lost    what the agent really loses. For a paid commission the two differ: its row keeps
     *                the full amount and the part taken back is only on the agent's account.
     */
    @Transactional
    public void commissionReduced(UUID commissionId, LocalDateTime at, BigDecimal dropped, BigDecimal lost) {
        book(Kind.COMMISSION, at, dropped, lost, null, null, commissionId);
    }

    /** An expense dated {@code at} left the reports (positive) or came in after the event (negative). */
    @Transactional
    public void expenseDropped(UUID expenseId, String category, LocalDateTime at, BigDecimal amount) {
        book(Kind.EXPENSE, at, amount, amount, category, null, expenseId);
    }

    /** Goods already sold turned out to cost more (positive) or less than they were booked at. Counts today. */
    @Transactional
    public void costOfSoldGoodsChanged(UUID purchaseOrderId, BigDecimal amount) {
        save(Kind.COST, LocalDateTime.now(), amount, null, null, purchaseOrderId);
    }

    private void book(Kind kind, LocalDateTime at, BigDecimal dropped, BigDecimal lost, String category,
                      UUID orderId, UUID referenceId) {
        if (at != null && periods.isClosedOn(at.toLocalDate())) {
            save(kind, at, dropped, category, orderId, referenceId);
            save(kind, LocalDateTime.now(), lost.negate(), category, orderId, referenceId);
        } else {
            save(kind, at != null ? at : LocalDateTime.now(), dropped.subtract(lost), category, orderId, referenceId);
        }
    }

    private void save(Kind kind, LocalDateTime at, BigDecimal amount, String category, UUID orderId, UUID referenceId) {
        BigDecimal rounded = amount.setScale(2, RoundingMode.HALF_UP);
        if (rounded.signum() != 0) {
            corrections.save(new ProfitCorrection(kind, at, rounded, category, orderId, referenceId));
        }
    }
}
