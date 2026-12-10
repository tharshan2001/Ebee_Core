package com.ebee.expense.service;

import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.finance.dto.PaymentAccountRequest;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Creating expenses against the real schema, with its constraints. */
@Transactional
class ExpenseCreationDbTest extends RealDatabaseTest {

    @Autowired private ExpenseService expenseService;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private MoneyAccountService moneyAccountService;
    @Autowired private AccountTransactionRepository transactionRepository;

    @Test
    void mileageExpenseIsSavedWithItsAmountAndDistance() {
        ExpenseRequest request = request(ExpenseCategory.MILEAGE);
        request.setDistanceKm(new BigDecimal("12.50"));

        var saved = expenseService.createExpense(request, null);
        expenseRepository.flush();

        var expense = expenseRepository.findById(saved.getId()).orElseThrow();
        assertThat(expense.getAmount()).isEqualByComparingTo("500");
        assertThat(expense.getDistanceKm()).isEqualByComparingTo("12.50");
    }

    @Test
    void mileageExpenseWithoutDistanceIsRefused() {
        assertThatThrownBy(() -> expenseService.createExpense(request(ExpenseCategory.MILEAGE), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Distance km is required");
    }

    @Test
    void adminExpenseIsPaidFromTheDefaultExpenseAccountOnce() {
        UUID account = defaultExpenseAccount();

        var saved = expenseService.createExpense(request(ExpenseCategory.PARKING), null);

        assertThat(saved.getStatus()).isEqualTo(ExpenseStatus.APPROVED);
        assertThat(movements(saved.getId())).singleElement().satisfies(movement -> {
            assertThat(movement.getAccount().getId()).isEqualTo(account);
            assertThat(movement.getDirection()).isEqualTo(AccountTransaction.Direction.OUT);
            assertThat(movement.getAmount()).isEqualByComparingTo("500");
        });
        assertThat(moneyAccountService.balance(account, LocalDate.now())).isEqualByComparingTo("-500");
        assertThatThrownBy(() -> expenseService.approveExpense(saved.getId()))
                .hasMessageContaining("not in PENDING status");
    }

    @Test
    void pendingExpenseMovesNoMoneyUntilApproved() {
        UUID account = defaultExpenseAccount();

        // Only staff expenses are approved on the spot; an agent's waits for an admin.
        signInAsNewUser(RoleType.AGENT);
        var saved = expenseService.createExpense(request(ExpenseCategory.PARKING), null);
        signInAs(admin);

        assertThat(saved.getStatus()).isEqualTo(ExpenseStatus.PENDING);
        assertThat(movements(saved.getId())).isEmpty();
        expenseService.approveExpense(saved.getId());
        assertThat(movements(saved.getId())).hasSize(1);
        assertThat(moneyAccountService.balance(account, LocalDate.now())).isEqualByComparingTo("-500");
    }

    /** Outside the class transaction, so the read runs in its own read-only one as it does in the app. */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void anExpenseCanBeOpened() {
        // An agent's expense stays pending, so this committed row moves no money.
        signInAsNewUser(RoleType.AGENT);
        var saved = expenseService.createExpense(request(ExpenseCategory.PARKING), null);

        assertThat(expenseService.getExpenseById(saved.getId()).getId()).isEqualTo(saved.getId());
    }

    /** A fresh, empty account set as the default for expenses, so balances are exact on any database. */
    private UUID defaultExpenseAccount() {
        UUID id = moneyAccountService.createAccount(new PaymentAccountRequest("Petty cash " + suffix,
                PaymentAccount.Type.CASH, null, null, null, null, null)).id();
        moneyAccountService.setDefault("EXPENSE", id);
        return id;
    }

    private List<AccountTransaction> movements(UUID expenseId) {
        return transactionRepository.findAll().stream()
                .filter(t -> expenseId.equals(t.getReferenceId()))
                .toList();
    }

    private ExpenseRequest request(ExpenseCategory category) {
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(category);
        request.setAmount(new BigDecimal("500"));
        request.setDescription("Delivery run " + suffix);
        request.setDateIncurred(LocalDate.now());
        return request;
    }
}
