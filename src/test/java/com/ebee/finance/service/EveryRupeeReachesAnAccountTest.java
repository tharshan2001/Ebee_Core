package com.ebee.finance.service;

import com.ebee.adjustment.dto.AdjustmentDtos;
import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.common.enums.District;
import com.ebee.customer.dto.AdjustAdvanceRequest;
import com.ebee.customer.dto.AdjustOutstandingRequest;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.dto.PaymentAccountRequest;
import com.ebee.finance.entity.PaymentAccount;
import com.ebee.finance.repository.PaymentAccountRepository;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.InitiateReturnExchangeRequest;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.ReviewReturnExchangeRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.enums.ReturnExchangeResolution;
import com.ebee.order.service.OrderService;
import com.ebee.order.service.ReturnExchangeService;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Money the books say came in or went out has to show in the account it really moved through. */
@Transactional
class EveryRupeeReachesAnAccountTest extends RealDatabaseTest {

    @Autowired private MoneyAccountService accounts;
    @Autowired private PaymentAccountRepository accountRepository;
    @Autowired private OrderService orders;
    @Autowired private ReturnExchangeService returns;
    @Autowired private CustomerAccountService customers;
    @Autowired private ExpenseService expenses;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private InventoryService inventory;
    @Autowired private FinancialStatementService statements;
    @Autowired private EntityManager entityManager;

    private UUID cash;
    private UUID bank;
    private UUID cheques;
    private Customer customer;
    private Product honey;
    private String agentCode;

    @BeforeEach
    void ownAccounts() {
        cash = account("Till", PaymentAccount.Type.CASH);
        bank = account("Bank", PaymentAccount.Type.BANK);
        cheques = account("Cheques", PaymentAccount.Type.CHEQUES_IN_HAND);
        List.of("CASH", "COD", "REFUND", "EXPENSE").forEach(p -> accounts.setDefault(p, cash));
        List.of("BANK_TRANSFER", "CARD_PAYMENT").forEach(p -> accounts.setDefault(p, bank));
        accounts.setDefault("CHEQUE", cheques);
        ensureDefaultCommissionRate();
        agentCode = agent().getAgentCode();
        customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        honey = product("1000.00");
        inventory.recordPurchaseStocks(null, List.of(honey.getId()), List.of(BigDecimal.TEN),
                List.of(new BigDecimal("600.00")), List.of("Opening"));
    }

    private UUID account(String name, PaymentAccount.Type type) {
        return accounts.createAccount(new PaymentAccountRequest(name + " " + suffix, type, null, null, null, null, null)).id();
    }

    private OrderResponse paidOrder(PaymentMethod method) {
        return order(method, new BigDecimal("1000.00"));
    }

    private OrderResponse order(PaymentMethod method, BigDecimal paid) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(honey.getItemCode());
        item.setQuantity(BigDecimal.ONE);
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agentCode);
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(method);
        request.setPaidAmount(paid);
        request.setChequeNumber("000123");
        request.setProofFileUrl("https://example.test/slip.jpg");
        request.setItems(List.of(item));
        return orders.createOrder(request);
    }

    private void returnAll(OrderResponse placed, ReturnExchangeResolution resolution) {
        Order order = orderRepository.findById(placed.getId()).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        order.setDeliveredAt(java.time.LocalDateTime.now());
        orderRepository.saveAndFlush(order);
        var request = returns.initiateReturnExchange(order.getId(), new InitiateReturnExchangeRequest(
                List.of(new com.ebee.order.dto.ReturnItemRequest(order.getItems().get(0).getId(), BigDecimal.ONE)), "Leaking"));
        returns.reviewReturnExchange(request.id(), new ReviewReturnExchangeRequest(new BigDecimal("1000.00"), resolution, null), admin.getId());
    }

    private void assertHeld(UUID account, String amount) {
        entityManager.flush();
        assertThat(accounts.balance(account, LocalDate.now())).isEqualByComparingTo(amount);
    }

    @Test
    void aReturnPaidInCash_leavesTheTill_evenWhenTheCustomerPaidByBank() {
        returnAll(paidOrder(PaymentMethod.BANK_TRANSFER), ReturnExchangeResolution.CASH);
        assertHeld(bank, "1000.00");
        assertHeld(cash, "-1000.00");
    }

    @Test
    void aReturnPaidByBank_leavesTheBank_evenWhenTheCustomerPaidCash() {
        returnAll(paidOrder(PaymentMethod.CASH), ReturnExchangeResolution.BANK_TRANSFER);
        assertHeld(cash, "1000.00");
        assertHeld(bank, "-1000.00");
    }

    @Test
    void cancellingAfterTheChequeWasBanked_refundsFromTheBank() {
        OrderResponse order = paidOrder(PaymentMethod.CHEQUE);
        assertHeld(cheques, "1000.00");
        accounts.depositCheques(cheques, bank, new BigDecimal("1000.00"), null, null);

        orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));

        assertHeld(cheques, "0");
        assertHeld(bank, "0");
    }

    @Test
    void aCreditOrderPaidByCheque_isRefundedFromTheBankTheChequeWentTo() {
        UUID otherBank = account("Other bank", PaymentAccount.Type.BANK);
        OrderResponse order = order(PaymentMethod.CREDIT, null);
        orders.recordPayment(order.getId(), new RecordPaymentRequest(new BigDecimal("1000.00"), PaymentMethod.CHEQUE, "000456", null));
        accounts.depositCheques(cheques, otherBank, new BigDecimal("1000.00"), null, null);

        orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));

        assertHeld(otherBank, "0");
        assertHeld(cash, "0");
        assertHeld(cheques, "0");
    }

    @Test
    void aChequePartlyRefundedBeforeItWasBanked_isRefundedFromTheBank() {
        OrderResponse order = order(PaymentMethod.CREDIT, null);
        orders.recordPayment(order.getId(), new RecordPaymentRequest(new BigDecimal("1000.00"), PaymentMethod.CHEQUE, "000457", null));
        accounts.recordCustomerRefund(order.getId(), new BigDecimal("100.00"), "CREDIT", null, "Part back");
        accounts.depositCheques(cheques, bank, new BigDecimal("900.00"), null, null);

        accounts.recordCustomerRefund(order.getId(), new BigDecimal("900.00"), "CREDIT", null, "The rest back");

        assertHeld(bank, "0");
        assertHeld(cash, "0");
        assertHeld(cheques, "0");
    }

    @Test
    void refundingABankedCheque_leavesALaterChequeInHand() {
        OrderResponse banked = paidOrder(PaymentMethod.CHEQUE);
        accounts.depositCheques(cheques, bank, new BigDecimal("1000.00"), null, null);
        customers.manualAdjustOutstanding(customer.getId(), new AdjustOutstandingRequest(new BigDecimal("1000.00"), LocalDate.now(), "Old debt"));
        customers.recordCustomerPayment(customer.getId(),
                new RecordPaymentRequest(new BigDecimal("1000.00"), PaymentMethod.CHEQUE, "000789", null));

        orders.cancelOrder(banked.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));

        assertHeld(cheques, "1000.00");
        assertHeld(bank, "0");
    }

    @Test
    void aCustomerPayment_needsItsChequeNumberOrSlip_andTheStatementShowsTheNumber() {
        customers.manualAdjustOutstanding(customer.getId(), new AdjustOutstandingRequest(new BigDecimal("50.00"), LocalDate.now(), "Old debt"));
        BigDecimal fifty = new BigDecimal("50.00");
        assertThatThrownBy(() -> customers.recordCustomerPayment(customer.getId(),
                new RecordPaymentRequest(fifty, PaymentMethod.CHEQUE, " ", null))).hasMessageContaining("Cheque number");
        assertThatThrownBy(() -> customers.recordCustomerPayment(customer.getId(),
                new RecordPaymentRequest(fifty, PaymentMethod.BANK_TRANSFER, null, null))).hasMessageContaining("slip");

        customers.recordCustomerPayment(customer.getId(), new RecordPaymentRequest(fifty, PaymentMethod.CHEQUE, "778899", null));

        assertHeld(cheques, "50.00");
        assertThat(accounts.statement(cheques, LocalDate.now(), LocalDate.now()).lines())
                .anySatisfy(l -> assertThat(l.description()).contains("no. 778899"));
    }

    @Test
    void anAdvancePaidAhead_reachesTheTill_andKeepsTheBalanceSheetEven() {
        BigDecimal differenceBefore = statements.balanceSheet(LocalDate.now()).equityCheck().difference();
        BigDecimal collectedBefore = collectedToday();

        customers.manualAdjustAdvance(customer.getId(),
                new AdjustAdvanceRequest(new BigDecimal("700.00"), "Paid ahead", PaymentMethod.CASH, null, null, null));

        assertHeld(cash, "700.00");
        assertThat(statements.balanceSheet(LocalDate.now()).equityCheck().difference()).isEqualByComparingTo(differenceBefore);
        assertThat(collectedToday().subtract(collectedBefore)).isEqualByComparingTo("700.00");
        assertThatThrownBy(() -> customers.manualAdjustAdvance(customer.getId(),
                new AdjustAdvanceRequest(BigDecimal.TEN, "Paid ahead", PaymentMethod.CHEQUE, null, null, null)))
                .hasMessageContaining("Cheque number");
    }

    private BigDecimal collectedToday() {
        entityManager.flush();
        return orderRepository.sumCollectedRevenueByDateRange(LocalDate.now().atStartOfDay(), LocalDate.now().plusDays(1).atStartOfDay());
    }

    @Test
    void anOfficeExpense_leavesTheAccountThatWasChosen() {
        ExpenseRequest request = new ExpenseRequest();
        request.setCategory(ExpenseCategory.PARKING);
        request.setAmount(new BigDecimal("300.00"));
        request.setDescription("Parking");
        request.setDateIncurred(LocalDate.now());
        request.setAccountId(bank);

        expenses.createExpense(request, null);

        assertHeld(bank, "-300.00");
        assertHeld(cash, "0");
    }

    @Test
    void moneyRecoveredOnBrokenStock_reachesAnAccount() {
        var line = new AdjustmentDtos.LineRequest(honey.getId(), AdjustmentDtos.Direction.DECREASE, BigDecimal.ONE, null, null, null);
        BigDecimal differenceBefore = statements.balanceSheet(LocalDate.now()).equityCheck().difference();

        adjustments.create(new AdjustmentDtos.CreateRequest(null, null, AdjustmentDtos.Type.ABNORMAL, "Broken jar",
                new BigDecimal("250.00"), cash, List.of(line)));

        assertHeld(cash, "250.00");
        assertThat(statements.balanceSheet(LocalDate.now()).equityCheck().difference()).isEqualByComparingTo(differenceBefore);
        assertThatThrownBy(() -> adjustments.create(new AdjustmentDtos.CreateRequest(null, null, AdjustmentDtos.Type.ABNORMAL,
                "Broken jar", new BigDecimal("601.00"), cash, List.of(line)))).hasMessageContaining("more than the loss");
        assertThatThrownBy(() -> adjustments.create(new AdjustmentDtos.CreateRequest(null, null, AdjustmentDtos.Type.NORMAL,
                "Count", BigDecimal.TEN, cash, List.of(line)))).hasMessageContaining("abnormal");
    }

    @Test
    void aDefaultAccountCannotBeSwitchedOff_andMoneyWithoutAnAccountIsRefused() {
        assertThatThrownBy(() -> accounts.updateAccount(cash,
                new PaymentAccountRequest("Till " + suffix, PaymentAccount.Type.CASH, null, null, null, null, false)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("default account for");
        PaymentAccount till = accountRepository.findById(cash).orElseThrow();
        till.setActive(false);
        accountRepository.saveAndFlush(till);

        assertThatThrownBy(() -> paidOrder(PaymentMethod.CASH)).hasMessageContaining("nothing was saved");
    }
}
