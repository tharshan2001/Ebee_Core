package com.ebee.commission.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.customer.entity.Customer;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.service.OrderService;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Requests racing over the same agent or order. Not transactional, so the rows are deleted afterwards. */
class CommissionConcurrencyIntegrationTest extends RealDatabaseTest {

    @Autowired private CommissionLifecycleService lifecycle;
    @Autowired private CommissionRepository commissions;
    @Autowired private OrderService orders;
    @Autowired private LedgerService ledger;
    @Autowired private JdbcTemplate jdbc;

    private final List<UUID> agentIds = new ArrayList<>();
    private final List<UUID> customerIds = new ArrayList<>();

    @AfterEach
    void deleteRows() {
        for (UUID agent : agentIds) {
            jdbc.update("DELETE FROM accounting_period_transactions WHERE reference_id IN (SELECT id FROM commissions WHERE agent_id = ?)", agent);
            jdbc.update("DELETE FROM agent_ledger WHERE agent_id = ?", agent);
            jdbc.update("DELETE FROM commissions WHERE agent_id = ?", agent);
        }
        for (UUID customer : customerIds) {
            jdbc.update("DELETE FROM accounting_period_transactions WHERE reference_id IN (SELECT id FROM orders WHERE customer_id = ?)", customer);
            jdbc.update("DELETE FROM customer_ledger WHERE customer_id = ?", customer);
            jdbc.update("DELETE FROM orders WHERE customer_id = ?", customer);
        }
    }

    private Agent newAgent() {
        Agent agent = agent();
        agentIds.add(agent.getId());
        return agent;
    }

    private Customer newCustomer() {
        Customer customer = customer();
        customerIds.add(customer.getId());
        return customer;
    }

    private Commission commission(Agent agent, Order order, CommissionStatus status) {
        return commissions.save(Commission.builder()
                .agent(agent)
                .order(order)
                .orderAmount(order.getTotalAmount())
                .commissionRate(new BigDecimal("10"))
                .commissionAmount(new BigDecimal("100.00"))
                .status(status)
                .approvedAt(LocalDateTime.now().minusDays(20))
                .build());
    }

    /** Runs the tasks at the same instant; returns how many succeeded. */
    private int race(Runnable... tasks) throws Exception {
        SecurityContext auth = SecurityContextHolder.getContext();
        ExecutorService pool = Executors.newFixedThreadPool(tasks.length);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Runnable task : tasks) {
                results.add(pool.submit(() -> {
                    SecurityContextHolder.setContext(auth);
                    start.await();
                    try {
                        task.run();
                        return true;
                    } catch (RuntimeException lost) {
                        return false;
                    } finally {
                        SecurityContextHolder.clearContext();
                    }
                }));
            }
            start.countDown();
            int ok = 0;
            for (Future<Boolean> result : results) {
                if (result.get(30, TimeUnit.SECONDS)) {
                    ok++;
                }
            }
            return ok;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void twoClawbacksForOneAgentBothCount() throws Exception {
        Agent agent = newAgent();
        Order first = order(agent, newCustomer(), "1000.00");
        Order second = order(agent, newCustomer(), "1000.00");
        commission(agent, first, CommissionStatus.PAID);
        commission(agent, second, CommissionStatus.PAID);

        int done = race(
                () -> lifecycle.cancelCommissionForOrder(first.getId()),
                () -> lifecycle.cancelCommissionForOrder(second.getId()));

        assertThat(done).isEqualTo(2);
        assertThat(agentRepository.findById(agent.getId()).orElseThrow().getClawbackBalance())
                .isEqualByComparingTo("200.00");
    }

    @Test
    void cancellingAnOrderTwiceAtOnceReversesItOnce() throws Exception {
        Agent agent = newAgent();
        Customer customer = newCustomer();
        Order order = order(agent, customer, "1000.00");
        order.setStatus(OrderStatus.PENDING);
        orderRepository.save(order);

        int done = race(
                () -> orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Twice")),
                () -> orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Twice")));

        assertThat(done).isEqualTo(1);
        assertThat(ledger.getCustomerBalance(customer.getId())).isEqualByComparingTo("-1000.00");
    }
}
