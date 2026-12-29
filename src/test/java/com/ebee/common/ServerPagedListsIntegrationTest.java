package com.ebee.common;

import com.ebee.agent.entity.Agent;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Lists the admin used to load whole, or search only one page of, against the real schema. */
@Transactional
@AutoConfigureMockMvc
class ServerPagedListsIntegrationTest extends RealDatabaseTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private jakarta.persistence.EntityManager em;
    @Autowired private com.ebee.order.service.OrderService orders;
    @Autowired private com.ebee.customer.service.CustomerService customers;
    @Autowired private com.ebee.accounting.service.LedgerService ledger;
    @Autowired private com.ebee.driver.service.DriverService drivers;
    @Autowired private com.ebee.agent.service.AgentService agents;
    @Autowired private com.ebee.commission.service.CommissionQueryService commissions;
    @Autowired private com.ebee.commission.repository.CommissionRepository commissionRepository;
    @Autowired private com.ebee.finance.service.MoneyAccountService accounts;
    @Autowired private com.ebee.finance.repository.PaymentAccountRepository accountRepository;
    @Autowired private com.ebee.inventory.service.InventoryService inventory;
    @Autowired private com.ebee.agent.application.service.AgentApplicationService applications;
    @Autowired private com.ebee.agent.application.repository.AgentApplicationRepository applicationRepository;

    private static final Sort NEWEST = Sort.by("createdAt").descending().and(Sort.by("id"));

    @Test
    void aCustomersOrders_areFilteredOverEveryPage() {
        var customer = customer();
        Agent mine = agent();
        Agent other = agent();
        for (int i = 0; i < 3; i++) {
            order(mine, customer, "100.00");
        }
        Order odd = order(other, customer, "4321.00");
        odd.setStatus(OrderStatus.PENDING);
        orderRepository.saveAndFlush(odd);

        var page = PageRequest.of(0, 1, NEWEST);
        var delivered = orders.getCustomerOrdersPaginated(customer.getId(), OrderStatus.DELIVERED, null, page);
        assertThat(delivered.getTotalElements()).isEqualTo(3);
        assertThat(delivered.getContent()).hasSize(1);
        assertThat(orders.getCustomerOrdersPaginated(customer.getId(), null, "4321", page).getContent())
                .singleElement().satisfies(o -> assertThat(o.getOrderNumber()).isEqualTo(odd.getOrderNumber()));
        assertThat(orders.getCustomerOrdersPaginated(customer.getId(), null, odd.getOrderNumber().toLowerCase(), page)
                .getTotalElements()).isEqualTo(1);

        signInAs(mine.getUser());
        assertThat(orders.getCustomerOrdersPaginated(customer.getId(), null, null, page).getTotalElements()).isEqualTo(3);
        assertThat(orders.getCustomerOrdersPaginated(customer.getId(), null, "4321", page).getTotalElements()).isZero();
        assertThat(orders.getMyOrdersPaginated(OrderStatus.DELIVERED, LocalDate.now(), suffix, page).getTotalElements()).isEqualTo(3);
        assertThat(orders.getMyOrdersPaginated(OrderStatus.PENDING, null, null, page).getTotalElements()).isZero();
        assertThat(orders.getMyOrdersPaginated(null, LocalDate.now().plusDays(1), null, page).getTotalElements()).isZero();
    }

    @Test
    void theCustomerLedger_reachesItsLaterPages() {
        var c = customer();
        for (int i = 1; i <= 3; i++) {
            ledger.recordCustomerAdjustment(c.getId(), new BigDecimal(i * 10), LocalDate.now(), "entry " + i, "test", admin.getId());
        }
        em.flush();
        var second = customers.getCustomerLedger(c.getId(), null, null, null, PageRequest.of(1, 2));
        assertThat(second.getTotalElements()).isEqualTo(3);
        assertThat(second.getContent()).hasSize(1);
        assertThat(customers.getCustomerLedger(c.getId(), "ADJUSTMENT", null, null, PageRequest.of(0, 2)).getTotalElements()).isEqualTo(3);
        assertThat(customers.getCustomerLedger(c.getId(), "PAYMENT", null, null, PageRequest.of(0, 2)).getTotalElements()).isZero();
        assertThat(customers.getCustomerLedger(c.getId(), null, java.time.LocalDateTime.now().plusDays(1), null,
                PageRequest.of(0, 2)).getTotalElements()).isZero();
    }

    @Test
    void customerCounts_coverOnlyWhatTheUserMaySee() {
        var before = customers.getCounts();
        Agent agent = agent();
        var bought = customer();
        bought.setCreatedByUserId(agent.getUser().getId());
        var never = customer();
        never.setCreatedByUserId(agent.getUser().getId());
        order(agent, bought, "10.00");
        order(agent, bought, "10.00");
        em.flush();

        var after = customers.getCounts();
        assertThat(after.total() - before.total()).isEqualTo(2);
        assertThat(after.withOrders() - before.withOrders()).isEqualTo(1);

        signInAs(agent.getUser());
        assertThat(customers.getCounts()).isEqualTo(new com.ebee.customer.dto.CustomerCounts(2, 1, 1));
    }

    @Test
    void driversAndAgents_areSearchedAndCounted() {
        var before = drivers.countByAvailability();
        var driverUser = signInAsNewUser(RoleType.DRIVER);
        em.persist(com.ebee.driver.entity.Driver.builder().user(driverUser).licenseNumber("LIC-" + suffix)
                .availability(com.ebee.driver.enums.DriverAvailability.OFFLINE).build());
        em.flush();
        assertThat(drivers.searchDrivers(null, "lic-" + suffix, PageRequest.of(0, 5, NEWEST)).getTotalElements()).isEqualTo(1);
        assertThat(drivers.searchDrivers(com.ebee.driver.enums.DriverAvailability.ON_TRIP, "lic-" + suffix,
                PageRequest.of(0, 5, NEWEST)).getTotalElements()).isZero();
        assertThat(drivers.countByAvailability().get(com.ebee.driver.enums.DriverAvailability.OFFLINE))
                .isEqualTo(before.get(com.ebee.driver.enums.DriverAvailability.OFFLINE) + 1);

        var counts = agents.getCounts();
        Agent suspended = agent();
        suspended.setIsActive(false);
        agentRepository.saveAndFlush(suspended);
        String code = suspended.getAgentCode().toLowerCase();
        assertThat(agents.listAgents(code, null, PageRequest.of(0, 5, NEWEST)).getTotalElements()).isEqualTo(1);
        assertThat(agents.listAgents(code, false, PageRequest.of(0, 5, NEWEST)).getTotalElements()).isEqualTo(1);
        assertThat(agents.listAgents(code, true, PageRequest.of(0, 5, NEWEST)).getTotalElements()).isZero();
        assertThat(agents.listAgents(null, false, PageRequest.of(0, 5, NEWEST)).getTotalElements())
                .isEqualTo(counts.suspended() + 1);
        assertThat(agents.getCounts().suspended()).isEqualTo(counts.suspended() + 1);
    }

    @Test
    void commissionStages_arePagedWithTotalsOverEveryPage() {
        Agent agent = agent();
        for (int i = 0; i < 3; i++) {
            commissionRepository.save(Commission.builder().agent(agent).order(order(agent, customer(), "1000.00"))
                    .orderAmount(new BigDecimal("1000.00")).commissionRate(new BigDecimal("10"))
                    .commissionAmount(new BigDecimal("100.00")).status(CommissionStatus.PROCESSING)
                    .calculatedAt(java.time.LocalDateTime.now()).build());
        }
        em.flush();
        var page = commissions.getCommissionsByStatus(CommissionStatus.PROCESSING,
                PageRequest.of(0, 2, Sort.by("calculatedAt").descending().and(Sort.by("id"))));
        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getTotalElements()).isGreaterThanOrEqualTo(3);

        var totals = commissions.getStageTotals(agent.getId());
        assertThat(totals).hasSize(CommissionStatus.values().length);
        assertThat(totals).filteredOn(t -> t.status() == CommissionStatus.PROCESSING).singleElement().satisfies(t -> {
            assertThat(t.count()).isEqualTo(3);
            assertThat(t.amount()).isEqualByComparingTo("300");
            assertThat(t.toPay()).isEqualByComparingTo("300");
        });
        assertThat(commissions.getStageTotals(null)).filteredOn(t -> t.status() == CommissionStatus.PROCESSING)
                .singleElement().satisfies(t -> assertThat(t.count()).isEqualTo(page.getTotalElements()));

        // What an agent owes from returns comes off what is paid to them, and never off another agent's money.
        BigDecimal before = toPay(null);
        agent.setClawbackBalance(new BigDecimal("135.00"));
        agentRepository.saveAndFlush(agent);
        assertThat(toPay(agent.getId())).isEqualByComparingTo("165");
        assertThat(toPay(null)).isEqualByComparingTo(before.subtract(new BigDecimal("135")));
        agent.setClawbackBalance(new BigDecimal("900.00"));
        agentRepository.saveAndFlush(agent);
        assertThat(toPay(agent.getId())).isZero();
        assertThat(toPay(null)).isEqualByComparingTo(before.subtract(new BigDecimal("300")));
    }

    private BigDecimal toPay(UUID agentId) {
        return commissions.getStageTotals(agentId).stream().filter(t -> t.status() == CommissionStatus.PROCESSING)
                .findFirst().orElseThrow().toPay();
    }

    @Test
    void anAccountStatementsPages_addUpToTheWholeStatement() {
        PaymentAccount account = accountRepository.findAll().getFirst();
        LocalDate today = LocalDate.now();
        for (int i = 1; i <= 5; i++) {
            em.persist(new AccountTransaction(account, today, i % 2 == 0 ? AccountTransaction.Direction.OUT : AccountTransaction.Direction.IN,
                    new BigDecimal(i * 10), AccountTransaction.Type.values()[0], "TEST", UUID.randomUUID(), null, "line " + i, admin.getId()));
        }
        em.flush();
        em.clear();
        var whole = accounts.statement(account.getId(), today, today);
        var lines = new java.util.ArrayList<com.ebee.finance.dto.AccountStatement.Line>();
        for (int page = 0; page * 2 < whole.lines().size(); page++) {
            var part = accounts.statementPage(account.getId(), today, today, PageRequest.of(page, 2));
            assertThat(part.page().getTotalElements()).isEqualTo(whole.lines().size());
            assertThat(part.openingBalance()).isEqualByComparingTo(whole.openingBalance());
            assertThat(part.closingBalance()).isEqualByComparingTo(whole.closingBalance());
            lines.addAll(part.page().getContent());
        }
        assertThat(lines).hasSameSizeAs(whole.lines());
        assertThat(lines.getLast().balanceAfter()).isEqualByComparingTo(whole.closingBalance());
        assertThat(lines).extracting(com.ebee.finance.dto.AccountStatement.Line::id).doesNotHaveDuplicates();
    }

    @Test
    void expiringStock_countsEveryExpiredBatch_andApplicationsAreSearched() {
        var product = product("10.00");
        inventory.recordPurchaseStocks(null, List.of(product.getId()), List.of(BigDecimal.valueOf(4)),
                List.of(new BigDecimal("6.00")), List.of("in"));
        em.flush();
        long before = inventory.expiringStockPage(30, null, PageRequest.of(0, 1)).expired();
        em.createQuery("UPDATE InventoryLayer l SET l.expiryDate = :day WHERE l.inventory.id IN "
                        + "(SELECT i.id FROM Inventory i WHERE i.product.id = :product)")
                .setParameter("day", LocalDate.now().minusDays(1)).setParameter("product", product.getId()).executeUpdate();
        em.clear();
        var page = inventory.expiringStockPage(30, null, PageRequest.of(0, 1));
        assertThat(page.expired()).isEqualTo(before + 1);
        assertThat(page.page().getTotalElements()).isEqualTo(inventory.expiringStock(30, null).size());
        assertThat(inventory.expiringStockPage(30, UUID.randomUUID(), PageRequest.of(0, 1)).page().getTotalElements()).isZero();

        applicationRepository.saveAndFlush(com.ebee.agent.application.entity.AgentApplication.builder().firstName("Ap" + suffix)
                .lastName("Plicant").email("ap-" + suffix + "@ebee.test").phoneNumber("0770000000").build());
        assertThat(applications.search("ap" + suffix + " plic", PageRequest.of(0, 5)).getTotalElements()).isEqualTo(1);
        assertThat(applications.search("nobody-" + suffix, PageRequest.of(0, 5)).getTotalElements()).isZero();
    }

    @Test
    void theNewListEndpoints_answerAdminsOnly() throws Exception {
        String account = accountRepository.findAll().getFirst().getId().toString();
        for (String url : List.of("/api/drivers/counts", "/api/drivers?search=a", "/api/agents/counts", "/api/agents?active=false",
                "/api/commissions?status=PAID", "/api/commissions/stage-totals",
                "/api/commissions/agent/" + UUID.randomUUID() + "/paginated", "/api/payouts/page", "/api/locations/transfers/page",
                "/api/agent-applications/page", "/api/inventory/expiring/page",
                "/api/finance/accounts/" + account + "/statement/page?from=2026-01-01&to=2026-12-31")) {
            mockMvc.perform(get(url).with(user("admin").roles("ADMIN"))).andExpect(status().isOk());
            mockMvc.perform(get(url).with(user("agent").roles("AGENT"))).andExpect(status().isForbidden());
            mockMvc.perform(get(url).with(user("driver").roles("DRIVER"))).andExpect(status().isForbidden());
        }
        mockMvc.perform(get("/api/admin/db/audit/page").with(user("agent").roles("AGENT"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/db/audit/page").with(user("super").roles("SUPER_ADMIN"))).andExpect(status().isOk());
        mockMvc.perform(get("/api/customers/counts").with(user("driver").roles("DRIVER"))).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/commissions/my/stage-totals").with(user("driver").roles("DRIVER"))).andExpect(status().isForbidden());
    }
}
