package com.ebee.concurrency;

import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Parallel requests on a money path: exactly one may win. Not @Transactional (each request is its own
 * transaction, as in production), so it leaves a few rows behind: run it only on a scratch database.
 */
class MoneyPathConcurrencyTest extends RealDatabaseTest {

    @Autowired private ExpenseService expenseService;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private AccountTransactionRepository transactionRepository;

    @Test
    void fourParallelApprovalsOfOnePendingExpense_payOutExactlyOnce() throws Exception {
        signInAsNewUser(RoleType.AGENT); // only staff expenses are approved on the spot; an agent's waits
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(ExpenseCategory.PARKING);
        request.setAmount(new BigDecimal("500"));
        request.setDescription("Parallel approve " + suffix);
        request.setDateIncurred(LocalDate.now());
        UUID id = expenseService.createExpense(request, null).getId();
        signInAs(admin);
        assertThat(expenseRepository.findById(id).orElseThrow().getStatus()).isEqualTo(ExpenseStatus.PENDING);

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                        admin.getEmail(), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
                start.await();
                try {
                    expenseService.approveExpense(id);
                    return true;
                } catch (RuntimeException e) {
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        start.countDown();
        int wins = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) wins++;
        }
        pool.shutdown();

        long payouts = transactionRepository.findAll().stream()
                .filter(t -> id.equals(t.getReferenceId()) && t.getDirection() == AccountTransaction.Direction.OUT)
                .count();
        assertThat(wins).isEqualTo(1);
        assertThat(payouts).isEqualTo(1);
    }
}
