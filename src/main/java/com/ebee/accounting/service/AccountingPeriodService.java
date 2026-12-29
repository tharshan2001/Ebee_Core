package com.ebee.accounting.service;

import com.ebee.accounting.entity.AccountingPeriod;
import com.ebee.accounting.entity.AccountingPeriodAudit;
import com.ebee.accounting.entity.AccountingPeriodTransaction;
import com.ebee.accounting.entity.FiscalYear;
import com.ebee.accounting.enums.PeriodStatus;
import com.ebee.common.exception.PeriodClosedException;
import com.ebee.accounting.repository.AccountingPeriodAuditRepository;
import com.ebee.accounting.repository.AccountingPeriodRepository;
import com.ebee.accounting.repository.AccountingPeriodTransactionRepository;
import com.ebee.accounting.repository.FiscalYearRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AccountingPeriodService {

    static final String SNAPSHOT_TYPE = "PERIOD_SNAPSHOT";


    private final AccountingPeriodRepository accountingPeriodRepository;
    private final AccountingPeriodAuditRepository accountingPeriodAuditRepository;
    private final AccountingPeriodTransactionRepository accountingPeriodTransactionRepository;
    private final FiscalYearRepository fiscalYearRepository;

    @Transactional(readOnly = true)
    public List<AccountingPeriod> getAllPeriods() {
        return accountingPeriodRepository.findAll();
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriod> getPeriodsByYear(Integer year) {
        return accountingPeriodRepository.findByYearOrderByMonth(year);
    }

    @Transactional(readOnly = true)
    public Optional<AccountingPeriod> getPeriodByMonthAndYear(Integer month, Integer year) {
        return accountingPeriodRepository.findByMonthAndYear(month, year);
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriod> getOpenPeriods() {
        return accountingPeriodRepository.findOpenPeriods();
    }

    @Transactional(readOnly = true)
    public boolean isPeriodOpen(Integer month, Integer year) {
        return accountingPeriodRepository.findByMonthAndYear(month, year)
                .map(p -> p.getStatus() == PeriodStatus.OPEN)
                .orElse(false);
    }

    /** Read-only: true when the month of this date is closed or archived. */
    @Transactional(readOnly = true)
    public boolean isClosedOn(LocalDate date) {
        return accountingPeriodRepository.findByMonthAndYear(date.getMonthValue(), date.getYear())
                .map(p -> p.getStatus() != PeriodStatus.OPEN)
                .orElse(false);
    }

    /** Read-only: true when this month's period exists and isn't open, so nothing can be posted. */
    @Transactional(readOnly = true)
    public boolean isCurrentPeriodBlocked() {
        LocalDate today = LocalDate.now();
        return accountingPeriodRepository.findByMonthAndYear(today.getMonthValue(), today.getYear())
                .map(p -> p.getStatus() != PeriodStatus.OPEN)
                .orElse(false);
    }

    @Transactional
    public AccountingPeriod openPeriod(Integer year, Integer month, UUID openedBy) {
        if (month == null || month < 1 || month > 12) {
            throw new IllegalArgumentException("Choose a month from 1 to 12");
        }
        FiscalYear fiscalYear = fiscalYearRepository.findByFiscalYear(year)
                .orElseThrow(() -> new IllegalArgumentException("Fiscal year not found: " + year));

        Optional<AccountingPeriod> existing = accountingPeriodRepository.findByMonthAndYear(month, year);

        if (existing.isPresent()) {
            AccountingPeriod period = existing.get();
            if (period.getStatus() == PeriodStatus.OPEN) {
                log.warn("Period {}/{} is already open", month, year);
                return period;
            }
            // Opening must not be a back door around reopen (super admin, with a reason) and archive.
            throw new IllegalStateException("Period " + year + "-" + String.format("%02d", month) + " is "
                    + period.getStatus() + "; it can only be reopened with a reason by a super admin");
        }

        AccountingPeriod period = AccountingPeriod.builder()
                .fiscalYear(fiscalYear)
                .month(month)
                .year(year)
                .status(PeriodStatus.OPEN)
                .startDate(LocalDate.of(year, month, 1))
                .endDate(LocalDate.of(year, month, 1).plusMonths(1).minusDays(1))
                .openedAt(LocalDateTime.now())
                .build();

        period = accountingPeriodRepository.save(period);
        auditPeriodChange(period.getId(), null, PeriodStatus.OPEN, openedBy, "Period opened");
        log.info("Opened period: {}/{}", month, year);

        return period;
    }

    @Transactional
    public AccountingPeriod closePeriod(UUID periodId, UUID closedBy, String reason) {
        AccountingPeriod period = accountingPeriodRepository.findByIdForUpdate(periodId)
                .orElseThrow(() -> new IllegalArgumentException("Period not found: " + periodId));

        if (period.getStatus() != PeriodStatus.OPEN) {
            throw new IllegalStateException("Can only close OPEN periods");
        }
        if (period.getStartDate() != null && period.getStartDate().isAfter(LocalDate.now())) {
            throw new IllegalStateException("Period " + period.getYear() + "-"
                    + String.format("%02d", period.getMonth()) + " has not started yet and cannot be closed");
        }

        // Capture balance snapshot before closing
        captureBalanceSnapshot(period, closedBy);

        PeriodStatus oldStatus = period.getStatus();
        period.setStatus(PeriodStatus.CLOSED);
        period.setClosedAt(LocalDateTime.now());
        period = accountingPeriodRepository.save(period);

        auditPeriodChange(periodId, oldStatus, PeriodStatus.CLOSED, closedBy, reason);
        log.info("Closed period: {} - {}", period.getYear() + "/" + period.getMonth(), reason);

        return period;
    }

    private void captureBalanceSnapshot(AccountingPeriod period, UUID closedBy) {
        // Record period summary as a snapshot transaction
        // Earlier snapshots (from a previous close before a reopen) aren't postings: leave them out,
        // or every re-close would add the old totals again.
        List<AccountingPeriodTransaction> transactions =
                accountingPeriodTransactionRepository.findByPeriodIdOrderByRecordedAtDesc(period.getId()).stream()
                        .filter(t -> !SNAPSHOT_TYPE.equals(t.getTransactionType()))
                        .toList();

        BigDecimal totalDebits = transactions.stream()
                .map(AccountingPeriodTransaction::getDebit)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal totalCredits = transactions.stream()
                .map(AccountingPeriodTransaction::getCredit)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        AccountingPeriodTransaction snapshot = AccountingPeriodTransaction.builder()
                .periodId(period.getId())
                .fiscalYear(period.getYear())
                .month(period.getMonth())
                .year(period.getYear())
                .transactionType(SNAPSHOT_TYPE)
                .debit(totalDebits)
                .credit(totalCredits)
                .description("Period-end activity snapshot (customer, supplier and agent ledgers are kept "
                        + "separately, so debits and credits are not expected to balance): "
                        + transactions.size() + " transactions, "
                        + "total debits=" + totalDebits + ", total credits=" + totalCredits)
                .recordedBy(closedBy)
                .recordedAt(LocalDateTime.now())
                .build();

        accountingPeriodTransactionRepository.save(snapshot);
        log.info("Captured balance snapshot for period {}/{}: {} transactions",
                period.getYear(), period.getMonth(), transactions.size());
    }

    @Transactional
    public AccountingPeriod reopenPeriod(UUID periodId, UUID reopenedBy, String reason) {
        AccountingPeriod period = accountingPeriodRepository.findByIdForUpdate(periodId)
                .orElseThrow(() -> new IllegalArgumentException("Period not found: " + periodId));

        if (period.getStatus() != PeriodStatus.CLOSED) {
            throw new IllegalStateException("Can only reopen CLOSED periods");
        }

        PeriodStatus oldStatus = period.getStatus();
        period.setStatus(PeriodStatus.OPEN);
        period.setClosedAt(null);
        period = accountingPeriodRepository.save(period);

        auditPeriodChange(periodId, oldStatus, PeriodStatus.OPEN, reopenedBy, reason);
        log.info("Reopened period: {} - {}", period.getYear() + "/" + period.getMonth(), reason);

        return period;
    }

    @Transactional
    public AccountingPeriod archivePeriod(UUID periodId, UUID archivedBy, String reason) {
        AccountingPeriod period = accountingPeriodRepository.findByIdForUpdate(periodId)
                .orElseThrow(() -> new IllegalArgumentException("Period not found: " + periodId));

        if (period.getStatus() == PeriodStatus.ARCHIVED) {
            throw new IllegalStateException("Period is already archived");
        }
        if (period.getStatus() == PeriodStatus.OPEN) {
            // Archiving an open month (a future one even) would block every booking in it.
            throw new IllegalStateException("Close " + monthName(period.getStartDate()) + " before you archive it");
        }

        PeriodStatus oldStatus = period.getStatus();
        period.setStatus(PeriodStatus.ARCHIVED);
        period = accountingPeriodRepository.save(period);

        auditPeriodChange(periodId, oldStatus, PeriodStatus.ARCHIVED, archivedBy, reason);
        log.info("Archived period: {} - {}", period.getYear() + "/" + period.getMonth(), reason);

        return period;
    }

    private void auditPeriodChange(UUID periodId, PeriodStatus oldStatus, PeriodStatus newStatus, UUID changedBy, String reason) {
        AccountingPeriod period = accountingPeriodRepository.findById(periodId).orElse(null);
        if (period == null) return;

        AccountingPeriodAudit audit = AccountingPeriodAudit.builder()
                .periodId(periodId)
                .fiscalYear(period.getYear())
                .month(period.getMonth())
                .year(period.getYear())
                .previousStatus(oldStatus)
                .newStatus(newStatus)
                .changedBy(changedBy)
                .changedAt(LocalDateTime.now())
                .reason(reason)
                .build();

        accountingPeriodAuditRepository.save(audit);
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriodAudit> getPeriodHistory(UUID periodId) {
        return accountingPeriodAuditRepository.findByPeriodIdOrderByChangedAtDesc(periodId);
    }

    /**
     * The current month's period, created on first use; throws {@link PeriodClosedException} when it
     * is CLOSED/ARCHIVED. Ledgers call this before writing their own row, so a closed period
     * rejects the posting before anything is written.
     */
    @Transactional
    public AccountingPeriod requireOpenCurrentPeriod(String transactionType) {
        LocalDate today = LocalDate.now();
        AccountingPeriod period = ensurePeriod(today);
        // Share-lock the row so a concurrent close waits for this posting to finish (and vice versa).
        period = accountingPeriodRepository.findByIdForShare(period.getId()).orElse(period);
        if (period.getStatus() != PeriodStatus.OPEN) {
            throw new PeriodClosedException("Accounting period " + today.getYear() + "-"
                    + String.format("%02d", today.getMonthValue()) + " is " + period.getStatus()
                    + "; reopen it before recording " + transactionType);
        }
        return period;
    }

    /**
     * For entries dated by hand. Refuses a date in or before a closed month, since anything dated
     * there would change that month's closing balances.
     */
    @Transactional(readOnly = true)
    public void requireDateAfterClosedPeriods(LocalDate date, String transactionType) {
        accountingPeriodRepository.findFirstByStatusNotOrderByEndDateDesc(PeriodStatus.OPEN)
                .filter(closed -> !date.isAfter(closed.getEndDate()))
                .ifPresent(closed -> {
                    throw new PeriodClosedException("The books are closed up to " + closed.getEndDate() + ", so "
                            + transactionType + " cannot be dated " + date + ". Use a later date, or reopen "
                            + (date.getYear() == closed.getYear() && date.getMonthValue() == closed.getMonth()
                                    ? monthName(date) : "every month from " + monthName(date) + " to " + monthName(closed.getEndDate())));
                });
    }

    /** For entries dated by hand: not in the future, and not in or before a closed month. */
    @Transactional(readOnly = true)
    public void requireBookableDate(LocalDate date, String transactionType) {
        if (date.isAfter(LocalDate.now())) {
            throw new IllegalArgumentException("The date of " + transactionType + " cannot be in the future");
        }
        requireDateAfterClosedPeriods(date, transactionType);
    }

    /** The first day of the first month that was ever opened, or null before there is one. */
    @Transactional(readOnly = true)
    public LocalDate booksBeganOn() {
        return accountingPeriodRepository.findFirstByOrderByStartDateAsc().map(AccountingPeriod::getStartDate).orElse(null);
    }

    private static String monthName(LocalDate date) {
        return date.getMonth().getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH) + " " + date.getYear();
    }

    @Transactional
    public AccountingPeriodTransaction recordPeriodTransaction(
            String transactionType,
            BigDecimal debit,
            BigDecimal credit,
            UUID referenceId,
            String referenceType,
            String description,
            UUID recordedBy) {

        LocalDate today = LocalDate.now();
        int month = today.getMonthValue();
        int year = today.getYear();

        // The period is created on first use, so nothing is lost before the monthly job runs.
        // A closed period rejects the whole operation (it used to drop the entry silently).
        AccountingPeriod period = requireOpenCurrentPeriod(transactionType);

        AccountingPeriodTransaction transaction = AccountingPeriodTransaction.builder()
                .periodId(period.getId())
                .fiscalYear(year)
                .month(month)
                .year(year)
                .transactionType(transactionType)
                .debit(debit)
                .credit(credit)
                .referenceId(referenceId)
                .referenceType(referenceType)
                .description(description)
                .recordedBy(recordedBy)
                .recordedAt(LocalDateTime.now())
                .build();

        log.info("Recorded period transaction: type={}, amount={}, period={}/{}",
                transactionType, debit.add(credit), month, year);

        return accountingPeriodTransactionRepository.save(transaction);
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriodTransaction> getPeriodTransactions(UUID periodId) {
        return accountingPeriodTransactionRepository.findByPeriodIdOrderByRecordedAtDesc(periodId);
    }

    @Transactional(readOnly = true)
    public List<AccountingPeriodTransaction> getTransactionsByPeriod(int fiscalYear, int month) {
        return accountingPeriodTransactionRepository.findByFiscalYearAndMonthOrderByRecordedAtDesc(fiscalYear, month);
    }

    @Scheduled(cron = "0 0 1 1 * *") // 1st of every month at 1:00 AM
    @SchedulerLock(name = "autoOpenAccountingPeriod", lockAtMostFor = "PT5M")
    @Transactional
    public void autoOpenCurrentMonthPeriod() {
        LocalDate today = LocalDate.now();
        int month = today.getMonthValue();
        int year = today.getYear();

        if (accountingPeriodRepository.findByMonthAndYear(month, year).isPresent()) {
            log.info("Period {}/{} already exists, skipping auto-open", year, month);
            return;
        }
        ensurePeriod(today);
        log.info("Auto-opened accounting period {}/{}", year, month);
    }

    /**
     * The accounting period for a date, creating its fiscal year and opening it if it doesn't
     * exist yet. (The monthly job used to call openPeriod(month, year) with the arguments swapped,
     * so periods were never auto-opened.)
     */
    private AccountingPeriod ensurePeriod(LocalDate date) {
        int month = date.getMonthValue();
        int year = date.getYear();
        Optional<AccountingPeriod> existing = accountingPeriodRepository.findByMonthAndYear(month, year);
        if (existing.isPresent()) {
            return existing.get();
        }
        // Two first postings of a month can arrive together: take a creation lock, then look again.
        accountingPeriodRepository.lockPeriodCreation();
        existing = accountingPeriodRepository.findByMonthAndYear(month, year);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (fiscalYearRepository.findByFiscalYear(year).isEmpty()) {
            fiscalYearRepository.save(FiscalYear.builder()
                    .fiscalYear(year)
                    .startDate(LocalDate.of(year, 1, 1))
                    .endDate(LocalDate.of(year, 12, 31))
                    .isActive(true)
                    .build());
            log.info("Auto-created fiscal year {}", year);
        }
        return openPeriod(year, month, null);
    }
}
