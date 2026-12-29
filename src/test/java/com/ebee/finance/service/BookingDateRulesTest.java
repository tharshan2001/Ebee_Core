package com.ebee.finance.service;

import com.ebee.accounting.entity.AccountingPeriod;
import com.ebee.accounting.entity.FiscalYear;
import com.ebee.accounting.repository.FiscalYearRepository;
import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.common.exception.PeriodClosedException;
import com.ebee.customer.dto.AdjustAdvanceRequest;
import com.ebee.customer.dto.AdjustOutstandingRequest;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.common.enums.District;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.dto.PaymentAccountRequest;
import com.ebee.finance.entity.AccountTransaction.Direction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.inventory.service.InventoryService;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Which dates money, stock and expenses may be booked on. */
@Transactional
class BookingDateRulesTest extends RealDatabaseTest {

    private static final BigDecimal AMOUNT = new BigDecimal("100.00");

    @Autowired private MoneyAccountService accounts;
    @Autowired private AccountingPeriodService periods;
    @Autowired private FiscalYearRepository fiscalYears;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private InventoryService inventory;
    @Autowired private ExpenseService expenses;

    private UUID cash;
    private UUID bank;
    private Customer customer;

    @BeforeEach
    void setUpAccounts() {
        cash = accounts.createAccount(new PaymentAccountRequest("Cash " + suffix, PaymentAccount.Type.CASH, null, null, null, null, null)).id();
        bank = accounts.createAccount(new PaymentAccountRequest("Bank " + suffix, PaymentAccount.Type.BANK, null, null, null, null, null)).id();
        customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
    }

    private AccountingPeriod month(int year, int month) {
        if (fiscalYears.findByFiscalYear(year).isEmpty()) {
            fiscalYears.save(FiscalYear.builder().fiscalYear(year).startDate(LocalDate.of(year, 1, 1))
                    .endDate(LocalDate.of(year, 12, 31)).isActive(true).build());
        }
        return periods.openPeriod(year, month, admin.getId());
    }

    private void closeThisMonth() {
        AccountingPeriod now = periods.requireOpenCurrentPeriod("test");
        periods.closePeriod(now.getId(), admin.getId(), "Month end");
    }

    @Test
    void nothingIsDatedInTheFuture() {
        LocalDate tomorrow = LocalDate.now().plusDays(1);
        assertThatThrownBy(() -> accounts.transfer(cash, bank, AMOUNT, tomorrow, null)).hasMessageContaining("future");
        assertThatThrownBy(() -> accounts.ownerMovement(cash, Direction.IN, AMOUNT, tomorrow, null)).hasMessageContaining("future");
        assertThatThrownBy(() -> accounts.setOpeningBalance(cash, AMOUNT, tomorrow)).hasMessageContaining("future");
        assertThatThrownBy(() -> customerAccounts.manualAdjustOutstanding(customer.getId(),
                new AdjustOutstandingRequest(AMOUNT, tomorrow, "Old debt"))).hasMessageContaining("future");
    }

    @Test
    void aClosedMonthTakesNoStockChangesOrAdvances() {
        closeThisMonth();
        assertThatThrownBy(() -> customerAccounts.manualAdjustAdvance(customer.getId(), new AdjustAdvanceRequest(AMOUNT, "Paid ahead")))
                .isInstanceOf(PeriodClosedException.class);
        assertThatThrownBy(() -> inventory.writeOffExpired(null)).isInstanceOf(PeriodClosedException.class);
    }

    @Test
    void anExpenseBeforeTheBooksBegan_isRefused() {
        month(2001, 3);
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(ExpenseCategory.PARKING);
        request.setAmount(AMOUNT);
        request.setDescription("Parking");
        request.setDateIncurred(LocalDate.of(2001, 2, 28));
        assertThatThrownBy(() -> expenses.requireBookable(request)).hasMessageContaining("books begin on 2001-03-01");
        request.setDateIncurred(LocalDate.of(2001, 3, 1));
        expenses.requireBookable(request);
        request.setLitres(BigDecimal.ONE.negate());
        assertThatThrownBy(() -> expenses.requireBookable(request)).hasMessageContaining("Litres");
    }

    @Test
    void theMessageNamesEveryMonthToReopen() {
        AccountingPeriod january = month(2001, 1);
        AccountingPeriod march = month(2001, 3);
        periods.closePeriod(march.getId(), admin.getId(), "Month end");
        assertThatThrownBy(() -> accounts.transfer(cash, bank, AMOUNT, january.getStartDate(), null))
                .hasMessageContaining("every month from January 2001 to March 2001");
    }

    @Test
    void onlyRealMonthsAreOpened_andOnlyClosedOnesArchived() {
        assertThatThrownBy(() -> periods.openPeriod(2001, 13, admin.getId())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> periods.openPeriod(2001, 0, admin.getId())).isInstanceOf(IllegalArgumentException.class);
        AccountingPeriod open = month(2001, 3);
        assertThatThrownBy(() -> periods.archivePeriod(open.getId(), admin.getId(), "Year end")).hasMessageContaining("Close March 2001");
    }
}
