package com.ebee.finance.service;

import com.ebee.accounting.entity.AccountingPeriod;
import com.ebee.accounting.entity.FiscalYear;
import com.ebee.accounting.repository.FiscalYearRepository;
import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.agent.entity.Agent;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.commission.service.CommissionLifecycleService;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.expense.service.ExpenseService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.report.dto.FinancialReport;
import com.ebee.report.dto.PeriodRange;
import com.ebee.report.service.FinancialReportService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.enums.RoleType;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Once a month is closed its profit stays as it was; whatever changes later counts on the day it happens. */
@Transactional
class ClosedMonthProfitTest extends RealDatabaseTest {

    private static final LocalDate THEN = LocalDate.of(2001, 3, 15);

    @Autowired private OrderService orders;
    @Autowired private InventoryService inventory;
    @Autowired private ExpenseService expenses;
    @Autowired private ExpenseRepository expenseRepository;
    @Autowired private CommissionRepository commissions;
    @Autowired private CommissionLifecycleService lifecycle;
    @Autowired private FinancialReportService reports;
    @Autowired private AccountingPeriodService periods;
    @Autowired private FiscalYearRepository fiscalYears;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private AccountingPeriod march;
    private UUID orderId;

    /** Two jars sold in March 2001: 2,000 sales, 1,200 cost, 150 commission. */
    @BeforeEach
    void sellInMarch() {
        ensureDefaultCommissionRate();
        fiscalYears.save(FiscalYear.builder().fiscalYear(2001).startDate(LocalDate.of(2001, 1, 1))
                .endDate(LocalDate.of(2001, 12, 31)).isActive(true).build());
        march = periods.openPeriod(2001, 3, admin.getId());
        Agent agent = agent();
        Customer customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        Product honey = product("1000.00");
        inventory.recordPurchaseStocks(null, List.of(honey.getId()), List.of(BigDecimal.TEN),
                List.of(new BigDecimal("600.00")), List.of("Opening"));
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(honey.getItemCode());
        item.setQuantity(BigDecimal.valueOf(2));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.COD);
        request.setItems(List.of(item));
        orderId = orders.createOrder(request).getId();
        entityManager.flush();
        jdbc.update("UPDATE orders SET created_at = ? WHERE id = ?", THEN.atTime(10, 0), orderId);
        jdbc.update("UPDATE commissions SET created_at = ? WHERE order_id = ?", THEN.atTime(10, 0), orderId);
        entityManager.clear();
    }

    private void closeMarch() {
        periods.closePeriod(march.getId(), admin.getId(), "Month end");
        entityManager.flush();
        entityManager.clear();
    }

    private void cancelOrder() {
        orders.cancelOrder(orderId, new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));
        entityManager.flush();
        entityManager.clear();
    }

    private FinancialReport march() {
        return reports.getProfitLoss(new PeriodRange(LocalDate.of(2001, 3, 1), LocalDate.of(2001, 3, 31)));
    }

    private FinancialReport today() {
        return reports.getProfitLoss(new PeriodRange(LocalDate.now(), LocalDate.now()));
    }

    private static BigDecimal netChange(FinancialReport before, FinancialReport after) {
        return after.getNetProfit().subtract(before.getNetProfit());
    }

    @Test
    void anOrderCancelledAfterTheClose_isTakenOffToday() {
        closeMarch();
        FinancialReport marchBefore = march();
        FinancialReport todayBefore = today();
        assertThat(marchBefore.getTotalRevenue()).isEqualByComparingTo("2000.00");
        assertThat(marchBefore.getTotalCostPrice()).isEqualByComparingTo("1200.00");

        cancelOrder();

        FinancialReport after = march();
        assertThat(after.getTotalRevenue()).isEqualByComparingTo("2000.00");
        assertThat(after.getTotalCostPrice()).isEqualByComparingTo("1200.00");
        assertThat(after.getTotalCommissions()).isEqualByComparingTo(marchBefore.getTotalCommissions());
        assertThat(after.getNetProfit()).isEqualByComparingTo(marchBefore.getNetProfit());
        assertThat(netChange(todayBefore, today())).isEqualByComparingTo(marchBefore.getNetProfit().negate());
    }

    @Test
    void anOrderCancelledWhileTheMonthIsOpen_leavesThatMonth() {
        FinancialReport todayBefore = today();

        cancelOrder();

        assertThat(march().getNetProfit()).isEqualByComparingTo("0");
        assertThat(netChange(todayBefore, today())).isEqualByComparingTo("0");
    }

    @Test
    void theSalesTrend_agreesWithTheProfitReport() {
        closeMarch();
        cancelOrder();

        List<Object[]> months = orderRepository.findTrend("month", THEN.withDayOfMonth(1).atStartOfDay(),
                THEN.plusMonths(1).withDayOfMonth(1).atStartOfDay());
        assertThat((BigDecimal) months.get(0)[2]).isEqualByComparingTo("2000.00");
    }

    @Test
    void paidCommissionTakenBack_comesBackIntoProfitToday() {
        jdbc.update("UPDATE commissions SET status = ?, paid_amount = commission_amount WHERE order_id = ?",
                CommissionStatus.PAID.name(), orderId);
        entityManager.clear();
        closeMarch();
        BigDecimal earned = march().getTotalCommissions();
        FinancialReport todayBefore = today();

        lifecycle.cancelCommissionForOrder(orderId);
        entityManager.flush();
        entityManager.clear();

        assertThat(march().getTotalCommissions()).isEqualByComparingTo(earned);
        assertThat(netChange(todayBefore, today())).isEqualByComparingTo(earned);
        assertThat(commissions.findCommissionByOrderId(orderId).orElseThrow().getStatus()).isEqualTo(CommissionStatus.CANCELLED);
    }

    @Test
    void anExpenseApprovedAfterTheClose_countsToday_andItsCancellationToo() {
        signInAsNewUser(RoleType.AGENT);
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(ExpenseCategory.PARKING);
        request.setAmount(new BigDecimal("300.00"));
        request.setDescription("Parking " + suffix);
        request.setDateIncurred(THEN);
        UUID id = expenses.createExpense(request, null).getId();
        signInAs(admin);
        closeMarch();
        FinancialReport marchBefore = march();
        FinancialReport todayBefore = today();

        expenses.approveExpense(id);
        entityManager.flush();
        entityManager.clear();

        assertThat(march().getTotalExpenses()).isEqualByComparingTo(marchBefore.getTotalExpenses());
        assertThat(netChange(todayBefore, today())).isEqualByComparingTo("-300.00");
        assertThat(expenseRepository.sumApprovedGroupByCategory(LocalDate.now(), LocalDate.now()))
                .anySatisfy(row -> assertThat(row[0]).isEqualTo(ExpenseCategory.PARKING));

        expenses.cancelExpense(id, "Entered twice");
        entityManager.flush();
        entityManager.clear();

        assertThat(march().getTotalExpenses()).isEqualByComparingTo(marchBefore.getTotalExpenses());
        assertThat(netChange(todayBefore, today())).isEqualByComparingTo("0");
    }
}
