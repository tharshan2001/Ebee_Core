package com.ebee.order.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Money a customer hands over has to end up both on their account and in a cash or bank account. */
@Transactional
class CustomerMoneyIntegrationTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private OrderPaymentService payments;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private InventoryService inventory;
    @Autowired private LedgerService ledger;
    @Autowired private PaymentRepository paymentRepository;
    @Autowired private AccountTransactionRepository accountTransactions;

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
    }

    private OrderResponse order(PaymentMethod method, String paid, PaymentMethod paidMethod) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(oil.getItemCode());
        item.setQuantity(BigDecimal.valueOf(2));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(method);
        request.setPaidAmount(paid == null ? null : new BigDecimal(paid));
        request.setPaidMethod(paidMethod);
        request.setItems(List.of(item));
        return orders.createOrder(request);
    }

    private static RecordPaymentRequest payment(String amount, PaymentMethod method) {
        return new RecordPaymentRequest(new BigDecimal(amount), method, null, null);
    }

    private BigDecimal owed() {
        return ledger.getCustomerBalance(customer.getId());
    }

    @Test
    void aCancelledOrderTakesNoPayment() {
        OrderResponse order = order(PaymentMethod.COD, null, null);
        orders.cancelOrder(order.getId(), new OrderSettlementRequest(RefundChoice.REFUND, "Changed mind"));

        assertThatThrownBy(() -> payments.recordPayment(order.getId(), payment("500.00", PaymentMethod.CASH)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cancelled");
        assertThat(owed()).isEqualByComparingTo("0");
    }

    @Test
    void creditIsNotAWayOfPaying() {
        OrderResponse order = order(PaymentMethod.COD, null, null);

        assertThatThrownBy(() -> payments.recordPayment(order.getId(), payment("500.00", PaymentMethod.CREDIT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> customerAccounts.recordCustomerPayment(customer.getId(), payment("500.00", PaymentMethod.CREDIT)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(owed()).isEqualByComparingTo("2000.00");
    }

    @Test
    void payingMoreThanIsOwedIsRefused() {
        order(PaymentMethod.COD, null, null);

        assertThatThrownBy(() -> customerAccounts.recordCustomerPayment(customer.getId(), payment("2500.00", PaymentMethod.CASH)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("more than");
    }

    @Test
    void moneyPaidOnACreditOrderReachesTheAccountItWasPaidInto() {
        OrderResponse order = order(PaymentMethod.CREDIT, "500.00", PaymentMethod.CASH);

        var upfront = paymentRepository.findByOrderIdOrderByCreatedAtAsc(order.getId()).get(0);
        assertThat(upfront.getPaymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(accountTransactions.findByReferenceTypeAndReferenceIdAndDirection(
                "PAYMENT", upfront.getId(), AccountTransaction.Direction.IN))
                .singleElement().satisfies(t -> assertThat(t.getAmount()).isEqualByComparingTo("500.00"));
        assertThat(order.getPaymentMethod()).isEqualTo(PaymentMethod.CREDIT);
        assertThat(owed()).isEqualByComparingTo("1500.00");
    }
}
