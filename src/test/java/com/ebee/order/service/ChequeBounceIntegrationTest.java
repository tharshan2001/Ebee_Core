package com.ebee.order.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.accounting.repository.AccountingPeriodRepository;
import com.ebee.accounting.service.AccountingPeriodService;
import com.ebee.common.exception.PeriodClosedException;
import com.ebee.customer.service.CustomerLedgerReconciliationService;
import com.ebee.expense.enums.ExpenseStatus;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.service.FinancialStatementService;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.finance.repository.PaymentAccountRepository;
import com.ebee.order.dto.BounceChequeRequest;
import com.ebee.order.entity.Payment;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A cheque the bank sent back: the money leaves the account it is in and the customer owes it again. */
@Transactional
class ChequeBounceIntegrationTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private OrderPaymentService payments;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private InventoryService inventory;
    @Autowired private LedgerService ledger;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private com.ebee.order.controller.OrderController controller;
    @Autowired private ChequeBounceService bounces;
    @Autowired private MoneyAccountService money;
    @Autowired private PaymentAccountRepository accounts;
    @Autowired private ExpenseRepository expenses;
    @Autowired private CustomerLedgerReconciliationService reconciliation;
    @Autowired private FinancialStatementService statements;
    @Autowired private AccountingPeriodService periods;
    @Autowired private AccountingPeriodRepository periodRepository;
    @Autowired private jakarta.persistence.EntityManager entityManager;

    private static final LocalDate TODAY = LocalDate.now();
    private PaymentAccount hand;
    private PaymentAccount bank;

    private Agent agent;
    private Customer customer;
    private Product oil;

    @BeforeEach
    void setUpData() {
        ensureDefaultCommissionRate();
        agent = agent();
        customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        oil = product("1000.00");
        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(BigDecimal.TEN),
                List.of(new BigDecimal("600.00")), List.of("Opening"));
        hand = accounts.save(new PaymentAccount("Cheques " + suffix, PaymentAccount.Type.CHEQUES_IN_HAND, null, null));
        bank = accounts.save(new PaymentAccount("Peoples Bank " + suffix, PaymentAccount.Type.BANK, null, null));
    }

    private OrderResponse order() {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(oil.getItemCode());
        item.setQuantity(BigDecimal.valueOf(2));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.COD);
        request.setItems(List.of(item));
        return orders.createOrder(request);
    }

    private RecordPaymentRequest cheque(String amount, String number) {
        return new RecordPaymentRequest(new BigDecimal(amount), PaymentMethod.CHEQUE, number, null, hand.getId());
    }

    private Payment only(OrderResponse order) {
        entityManager.flush();
        entityManager.clear();
        return paymentRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);
    }

    private static BounceChequeRequest today(String charge) {
        return new BounceChequeRequest(TODAY, charge == null ? null : new BigDecimal(charge));
    }

    private BigDecimal in(PaymentAccount account) {
        return money.balance(account.getId(), TODAY);
    }

    private BigDecimal owed() {
        return ledger.getCustomerBalance(customer.getId());
    }

    /** The orders, the ledger and the stored balance of the customer say the same. */
    private void customerAddsUp() {
        entityManager.flush();
        entityManager.clear();
        assertThat(reconciliation.reconcile(true)).noneMatch(r -> r.customerId().equals(customer.getId()));
    }

    @Test
    void aBankedChequeLeavesTheBankAndIsOwedAgain() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("1500.00", "004512"));
        payments.recordPayment(order.getId(), new RecordPaymentRequest(new BigDecimal("500.00"), PaymentMethod.CASH, null, null));
        money.depositCheques(hand.getId(), bank.getId(), new BigDecimal("1500.00"), TODAY, null);
        Payment payment = only(order);
        BigDecimal equity = statements.balanceSheet(TODAY).equity();
        BigDecimal collected = collectedToday();

        var preview = bounces.preview(order.getId(), payment.getId());
        assertThat(preview.accountName()).isEqualTo(bank.getName());
        assertThat(preview.amount()).isEqualByComparingTo("1500.00");
        assertThat(preview.otherOrders()).isEmpty();

        OrderResponse after = bounces.bounce(order.getId(), payment.getId(), today("350.00"));

        assertThat(after.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIALLY_PAID);
        assertThat(after.getPaidAmount()).isEqualByComparingTo("500.00");
        assertThat(after.getOutstandingBalance()).isEqualByComparingTo("1500.00");
        assertThat(owed()).isEqualByComparingTo("1500.00");
        assertThat(in(hand)).isEqualByComparingTo("0");
        assertThat(in(bank)).isEqualByComparingTo("-350.00");
        assertThat(expenses.findAll()).filteredOn(e -> e.getDescription().contains("cheque 004512")).singleElement()
                .satisfies(e -> {
                    assertThat(e.getAmount()).isEqualByComparingTo("350.00");
                    assertThat(e.getStatus()).isEqualTo(ExpenseStatus.APPROVED);
                });
        customerAddsUp();
        assertThat(payments.getPaymentHistory(order.getId()).get(0).bouncedOn()).isEqualTo(TODAY);
        // Only the bank's charge is a loss, and the cheque is not money collected.
        assertThat(statements.balanceSheet(TODAY).equity()).isEqualByComparingTo(equity.subtract(new BigDecimal("350.00")));
        assertThat(collectedToday()).isEqualByComparingTo(collected.subtract(new BigDecimal("1500.00")));
    }

    private BigDecimal collectedToday() {
        entityManager.flush();
        return orderRepository.sumCollectedRevenueByDateRange(TODAY.atStartOfDay(), TODAY.plusDays(1).atStartOfDay());
    }

    @Test
    void aChequeStillInHandLeavesTheHand() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "77"));
        // A deposit too small to have held this cheque was another one's.
        payments.recordPayment(order().getId(), cheque("300.00", "78"));
        money.depositCheques(hand.getId(), bank.getId(), new BigDecimal("300.00"), TODAY, null);

        OrderResponse after = bounces.bounce(order.getId(), only(order).getId(), today(null));

        assertThat(after.getPaymentStatus()).isEqualTo(PaymentStatus.UNPAID);
        assertThat(after.getPaidAt()).isNull();
        assertThat(in(hand)).isEqualByComparingTo("0");
        assertThat(in(bank)).isEqualByComparingTo("300.00");
        customerAddsUp();
    }

    @Test
    void aChequeThatPaidSeveralDebtsBouncesWhole() {
        OrderResponse first = order();
        OrderResponse second = order();
        customerAccounts.manualAdjustOutstanding(customer.getId(), new com.ebee.customer.dto.AdjustOutstandingRequest(
                new BigDecimal("400.00"), TODAY, "Old debt"));
        customerAccounts.recordCustomerPayment(customer.getId(), cheque("4400.00", "900"));
        assertThat(owed()).isEqualByComparingTo("0");
        Payment payment = only(second);

        var preview = bounces.preview(second.getId(), payment.getId());
        assertThat(preview.amount()).isEqualByComparingTo("4400.00");
        assertThat(preview.otherOrders()).containsExactly(first.getOrderNumber());

        bounces.bounce(second.getId(), payment.getId(), today(null));

        assertThat(owed()).isEqualByComparingTo("4400.00");
        assertThat(in(hand)).isEqualByComparingTo("0");
        customerAddsUp();
        assertThat(orderRepository.findById(first.getId()).orElseThrow().getOutstandingBalance()).isEqualByComparingTo("2000.00");
    }

    @Test
    void aChequeBouncesOnceAndCanBePaidAnew() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "55"));
        Payment payment = only(order);
        bounces.bounce(order.getId(), payment.getId(), today(null));
        entityManager.clear();

        assertThatThrownBy(() -> bounces.bounce(order.getId(), payment.getId(), today(null)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("already");

        payments.recordPayment(order.getId(), cheque("2000.00", "56"));
        assertThat(owed()).isEqualByComparingTo("0");
        // The refund comes from the new cheque only.
        orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));
        assertThat(in(hand)).isEqualByComparingTo("0");
        customerAddsUp();
    }

    @Test
    void aRefundedOrdersChequeIsStillOwed() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "61"));
        money.depositCheques(hand.getId(), bank.getId(), new BigDecimal("2000.00"), TODAY, null);
        Payment payment = only(order);
        orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));
        assertThat(owed()).isEqualByComparingTo("0");

        OrderResponse after = bounces.bounce(order.getId(), payment.getId(), today(null));

        assertThat(after.getOutstandingBalance()).isEqualByComparingTo("0");
        assertThat(owed()).isEqualByComparingTo("2000.00");
        customerAddsUp();
    }

    @Test
    void onlyAChequeOnAPossibleDayBounces() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("1000.00", "12"));
        payments.recordPayment(order.getId(), new RecordPaymentRequest(new BigDecimal("100.00"), PaymentMethod.CASH, null, null));
        entityManager.flush();
        List<Payment> paid = paymentRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());

        assertThatThrownBy(() -> bounces.bounce(order.getId(), paid.get(1).getId(), today(null)))
                .hasMessageContaining("Only a cheque");
        assertThatThrownBy(() -> bounces.bounce(order.getId(), paid.get(0).getId(), new BounceChequeRequest(TODAY.plusDays(1), null)))
                .hasMessageContaining("future");
        assertThatThrownBy(() -> bounces.bounce(order.getId(), paid.get(0).getId(), new BounceChequeRequest(TODAY.minusDays(1), null)))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> bounces.bounce(order().getId(), paid.get(0).getId(), today(null)))
                .hasMessageContaining("not found");
        assertThat(owed()).isEqualByComparingTo("2900.00");
    }

    @Test
    void aClosedMonthTakesNoBouncedCheque() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "31"));
        Payment payment = only(order);
        var month = periodRepository.findByMonthAndYear(TODAY.getMonthValue(), TODAY.getYear()).orElseThrow();
        periods.closePeriod(month.getId(), admin.getId(), "Month end");

        assertThatThrownBy(() -> bounces.bounce(order.getId(), payment.getId(), today(null)))
                .isInstanceOf(PeriodClosedException.class);
    }

    @Test
    void anAgentCannotRecordOne() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "32"));
        Payment payment = only(order);
        signInAs(agent.getUser());

        assertThatThrownBy(() -> controller.bounceCheque(order.getId(), payment.getId(), today(null)))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThatThrownBy(() -> controller.previewBounce(order.getId(), payment.getId()))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
    }

    @Test
    void anEarlierDaysBalanceSheetStaysRight() {
        OrderResponse order = order();
        payments.recordPayment(order.getId(), cheque("2000.00", "33"));
        Payment payment = only(order);
        LocalDate yesterday = TODAY.minusDays(1);
        org.junit.jupiter.api.Assumptions.assumeTrue(yesterday.getMonth() == TODAY.getMonth());
        entityManager.createNativeQuery("UPDATE payments SET created_at = created_at - INTERVAL '2 days' WHERE id = :id")
                .setParameter("id", payment.getId()).executeUpdate();
        entityManager.clear();
        BigDecimal equity = statements.balanceSheet(yesterday).equity();

        bounces.bounce(order.getId(), payment.getId(), new BounceChequeRequest(yesterday, null));
        entityManager.flush();

        // The money left yesterday and has been owed since yesterday.
        assertThat(statements.balanceSheet(yesterday).equity()).isEqualByComparingTo(equity);
    }
}
