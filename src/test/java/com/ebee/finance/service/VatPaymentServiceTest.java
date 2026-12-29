package com.ebee.finance.service;

import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.audit.service.AuditLogService;
import com.ebee.finance.dto.VatPaymentRequest;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.tax.entity.VatEntry;
import com.ebee.tax.repository.VatEntryRepository;
import com.ebee.tax.service.VatService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class VatPaymentServiceTest {

    private final VatEntryRepository entries = mock(VatEntryRepository.class);
    private final VatService vatService = mock(VatService.class);
    private final MoneyAccountService money = mock(MoneyAccountService.class);
    private final AccountingPeriodService periods = mock(AccountingPeriodService.class);
    private final AuditLogService audit = mock(AuditLogService.class);
    private final VatPaymentService service = new VatPaymentService(entries, vatService, money, periods, audit);
    private final UUID accountId = UUID.randomUUID();

    private void owed(String output, String input) {
        when(entries.sumTaxAsOf(eq(VatEntry.Direction.OUTPUT), any(LocalDate.class))).thenReturn(new BigDecimal(output));
        when(entries.sumTaxAsOf(eq(VatEntry.Direction.INPUT), any(LocalDate.class))).thenReturn(new BigDecimal(input));
    }

    @Test
    void payment_movesMoneyOut_andPostsANegativeOutputEntry() {
        owed("1800", "900");
        AccountTransaction txn = mock(AccountTransaction.class);
        UUID txnId = UUID.randomUUID();
        when(txn.getId()).thenReturn(txnId);
        when(money.recordMovement(eq(AccountTransaction.Direction.OUT), any(), eq("VAT_PAYMENT"), eq(accountId),
                eq(AccountTransaction.Type.VAT_PAYMENT), eq("VAT_PAYMENT"), any(), any())).thenReturn(txn);

        var response = service.pay(new VatPaymentRequest(new BigDecimal("600.004"), accountId, " Nov return "));

        assertThat(response.amount()).isEqualByComparingTo("600.00");
        assertThat(response.vatDueAfter()).isEqualByComparingTo("300.00");
        verify(periods).requireOpenCurrentPeriod("a VAT payment");
        verify(vatService).post(eq(VatEntry.Direction.OUTPUT), eq(VatEntry.SourceType.REMITTANCE), eq(txnId),
                eq("Nov return"), eq(BigDecimal.ZERO), eq(new BigDecimal("-600.00")));
    }

    @Test
    void payingMoreThanIsDue_isRefused_andNothingMoves() {
        owed("1800", "900");

        assertThatThrownBy(() -> service.pay(new VatPaymentRequest(new BigDecimal("900.01"), accountId, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Only LKR 900.00 VAT is due");
        verify(money, never()).recordMovement(any(), any(), any(), any(), any(), any(), any(), any());
        verify(vatService, never()).post(any(), any(), any(), any(), any(), any());
    }

    @Test
    void whenVatIsRefundable_nothingCanBePaid() {
        owed("100", "400");

        assertThatThrownBy(() -> service.pay(new VatPaymentRequest(new BigDecimal("1.00"), accountId, null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("Only LKR 0.00 VAT is due");
    }
}
