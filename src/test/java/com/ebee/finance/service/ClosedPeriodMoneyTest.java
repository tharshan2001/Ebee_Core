package com.ebee.finance.service;

import com.ebee.accounting.entity.AccountingPeriod;
import com.ebee.accounting.entity.FiscalYear;
import com.ebee.accounting.repository.FiscalYearRepository;
import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.common.exception.PeriodClosedException;
import com.ebee.finance.dto.PaymentAccountRequest;
import com.ebee.finance.entity.AccountTransaction.Direction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Dating money back into a closed month would rewrite a balance sheet already signed off. */
@Transactional
class ClosedPeriodMoneyTest extends RealDatabaseTest {

    /** A month long before any other test posts anything. */
    private static final LocalDate CLOSED_DAY = LocalDate.of(2001, 3, 15);
    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    @Autowired private MoneyAccountService accounts;
    @Autowired private AccountingPeriodService periods;
    @Autowired private FiscalYearRepository fiscalYears;

    private UUID cash;
    private UUID bank;

    @BeforeEach
    void closeAMonth() {
        cash = account("Cash " + suffix, PaymentAccount.Type.CASH);
        bank = account("Bank " + suffix, PaymentAccount.Type.BANK);
        close(2001, 3);
    }

    private void close(int year, int month) {
        fiscalYears.save(FiscalYear.builder().fiscalYear(year).startDate(LocalDate.of(year, 1, 1))
                .endDate(LocalDate.of(year, 12, 31)).isActive(true).build());
        AccountingPeriod period = periods.openPeriod(year, month, admin.getId());
        periods.closePeriod(period.getId(), admin.getId(), "Month end");
    }

    private UUID account(String name, PaymentAccount.Type type) {
        return accounts.createAccount(new PaymentAccountRequest(name, type, null, null, null, null, null)).id();
    }

    @Test
    void nothingCanBeDatedIntoTheClosedMonth() {
        assertThatThrownBy(() -> accounts.transfer(cash, bank, AMOUNT, CLOSED_DAY, null))
                .isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> accounts.ownerMovement(cash, Direction.IN, AMOUNT, CLOSED_DAY, null))
                .isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> accounts.setOpeningBalance(cash, AMOUNT, CLOSED_DAY))
                .isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> accounts.createAccount(new PaymentAccountRequest(
                "Till " + suffix, PaymentAccount.Type.CASH, null, null, AMOUNT, CLOSED_DAY, null)))
                .isInstanceOf(PeriodClosedException.class);
    }

    @Test
    void norBeforeIt_sinceThatWouldChangeItsClosingBalance() {
        assertThatThrownBy(() -> accounts.ownerMovement(cash, Direction.IN, AMOUNT, CLOSED_DAY.minusMonths(6), null))
                .isInstanceOf(PeriodClosedException.class)
                .hasMessageContaining("2001-03-31");
    }

    @Test
    void anOpeningBalanceInsideClosedBooksCannotBeRemoved() {
        accounts.setOpeningBalance(cash, AMOUNT, LocalDate.of(2002, 1, 1));
        close(2002, 1);

        assertThatThrownBy(() -> accounts.setOpeningBalance(cash, BigDecimal.ZERO, null))
                .isInstanceOf(PeriodClosedException.class);
    }

    @Test
    void laterDatesAreStillAccepted() {
        accounts.ownerMovement(cash, Direction.IN, AMOUNT, CLOSED_DAY.plusMonths(1), null);
        accounts.transfer(cash, bank, AMOUNT, null, null);

        assertThat(accounts.balance(bank, LocalDate.now())).isEqualByComparingTo(AMOUNT);
    }
}
