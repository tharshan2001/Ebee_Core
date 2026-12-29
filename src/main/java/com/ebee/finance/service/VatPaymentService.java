package com.ebee.finance.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.finance.dto.VatPaymentRequest;
import com.ebee.finance.dto.VatPaymentResponse;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.tax.entity.VatEntry;
import com.ebee.tax.repository.VatEntryRepository;
import com.ebee.tax.service.VatService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Pays VAT to the tax authority: the money leaves an account, and a negative entry lowers the VAT
 * owed, so the balance sheet's VAT payable goes down by the same amount.
 */
@Service
public class VatPaymentService {

    private final VatEntryRepository vatEntryRepository;
    private final VatService vatService;
    private final MoneyAccountService moneyAccountService;
    private final AccountingPeriodService accountingPeriodService;
    private final AuditLogService auditLogService;

    public VatPaymentService(VatEntryRepository vatEntryRepository, VatService vatService,
                             MoneyAccountService moneyAccountService, AccountingPeriodService accountingPeriodService,
                             AuditLogService auditLogService) {
        this.vatEntryRepository = vatEntryRepository;
        this.vatService = vatService;
        this.moneyAccountService = moneyAccountService;
        this.accountingPeriodService = accountingPeriodService;
        this.auditLogService = auditLogService;
    }

    /** VAT owed to the tax authority as of today (output minus input minus payments); negative = refundable. */
    @Transactional(readOnly = true)
    public BigDecimal vatDue() {
        LocalDate today = LocalDate.now();
        return vatEntryRepository.sumTaxAsOf(VatEntry.Direction.OUTPUT, today)
                .subtract(vatEntryRepository.sumTaxAsOf(VatEntry.Direction.INPUT, today));
    }

    @Transactional
    public VatPaymentResponse pay(VatPaymentRequest request) {
        BigDecimal amount = request.amount().setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("The VAT payment must be more than zero");
        }
        vatEntryRepository.lockPayments();
        BigDecimal due = vatDue();
        if (amount.compareTo(due) > 0) {
            throw new IllegalStateException("Only LKR " + due.max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).toPlainString()
                    + " VAT is due, so LKR " + amount.toPlainString() + " cannot be paid");
        }
        accountingPeriodService.requireOpenCurrentPeriod("a VAT payment");

        String reference = request.reference() == null || request.reference().isBlank() ? null : request.reference().trim();
        AccountTransaction txn = moneyAccountService.recordMovement(AccountTransaction.Direction.OUT, amount, "VAT_PAYMENT",
                request.accountId(), AccountTransaction.Type.VAT_PAYMENT, "VAT_PAYMENT", null,
                "VAT paid to the tax authority" + (reference != null ? " (" + reference + ")" : ""));
        vatService.post(VatEntry.Direction.OUTPUT, VatEntry.SourceType.REMITTANCE, txn.getId(),
                reference, BigDecimal.ZERO, amount.negate());
        auditLogService.record(AuditAction.CREATE, "VatPayment", txn.getId(),
                "VAT payment LKR " + amount.toPlainString() + (reference != null ? " (" + reference + ")" : ""));
        return new VatPaymentResponse(txn.getId(), LocalDate.now(), amount, due.subtract(amount));
    }
}
