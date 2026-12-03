package com.ebee.expense.service;

import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Creating expenses against the real schema, with its constraints. */
@Transactional
class ExpenseCreationDbTest extends RealDatabaseTest {

    @Autowired private ExpenseService expenseService;
    @Autowired private ExpenseRepository expenseRepository;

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

    private ExpenseRequest request(ExpenseCategory category) {
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(category);
        request.setAmount(new BigDecimal("500"));
        request.setDescription("Delivery run " + suffix);
        request.setDateIncurred(LocalDate.now());
        return request;
    }
}
