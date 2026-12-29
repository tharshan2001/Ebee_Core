package com.ebee.delivery.service;

import com.ebee.agent.entity.Agent;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.dto.DeliveryStatusUpdateRequest;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.enums.DriverAvailability;
import com.ebee.driver.service.DriverAppService;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.finance.service.MoneyAccountService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.*;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.service.OrderPaymentService;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.report.dto.PeriodRange;
import com.ebee.report.service.DeliveryReportService;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What happens to money, reports and the order when a delivery fails. */
@Transactional
@RecordApplicationEvents
class FailedDeliveryIntegrationTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private OrderPaymentService payments;
    @Autowired private InventoryService inventory;
    @Autowired private DeliveryService deliveries;
    @Autowired private DeliveryReportService reports;
    @Autowired private DriverRepository driverRepository;
    @Autowired private MoneyAccountService money;
    @Autowired private DriverAppService driverApp;
    @Autowired private jakarta.persistence.EntityManager em;
    @Autowired private ApplicationEvents events;

    private Agent agent;
    private Customer customer;
    private Product oil;
    private User driverUser;
    private Driver driver;

    @BeforeEach
    void setUpData() {
        ensureDefaultCommissionRate();
        agent = agent();
        customer = customer();
        customer.setAddress(com.ebee.customer.entity.Address.builder()
                .customer(customer).district(com.ebee.common.enums.District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        oil = product("1000.00");
        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(BigDecimal.valueOf(10)),
                List.of(new BigDecimal("600.00")), List.of("Opening"));
        driverUser = signInAsNewUser(RoleType.AGENT);
        signInAs(admin);
        driver = driverRepository.save(Driver.builder().user(driverUser).build());
    }

    private OrderResponse shippedOrder(int qty) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(oil.getItemCode());
        item.setQuantity(BigDecimal.valueOf(qty));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.COD);
        request.setItems(List.of(item));
        OrderResponse order = orders.createOrder(request);
        orders.updateOrderStatus(order.getId(), OrderStatus.SHIPPED);
        var entity = orderRepository.findById(order.getId()).orElseThrow();
        entity.setDeliveryAssignedTo(driverUser);
        entity.setDeliveryStatus(DeliveryStatus.ASSIGNED);
        em.flush();
        return order;
    }

    private void move(OrderResponse order, DeliveryStatus status, RefundChoice choice) {
        DeliveryStatusUpdateRequest request = new DeliveryStatusUpdateRequest();
        request.setStatus(status);
        request.setReason("Nobody home " + suffix);
        request.setRefundChoice(choice);
        deliveries.updateDeliveryStatus(order.getId(), request);
        em.flush();
    }

    private PeriodRange today() {
        return new PeriodRange(LocalDate.now(), LocalDate.now());
    }

    private long reasonCount() {
        return reports.getFailureReasons(today()).stream()
                .filter(r -> r.getReason().equals("Nobody home " + suffix))
                .mapToLong(r -> r.getCount()).sum();
    }

    private long driverFails() {
        return reports.getByDriver(today()).stream()
                .filter(r -> r.getDriverId().equals(driverUser.getId()))
                .mapToLong(r -> r.getFailCount()).sum();
    }

    private Map<String, BigDecimal> accountBalances() {
        return money.listAccounts(LocalDate.now()).stream()
                .collect(Collectors.toMap(a -> a.name(), a -> a.balance()));
    }

    private BigDecimal change(Map<String, BigDecimal> before, String account) {
        return accountBalances().get(account).subtract(before.get(account));
    }

    private void pay(OrderResponse order, String amount, PaymentMethod method) {
        payments.recordPayment(order.getId(), new RecordPaymentRequest(new BigDecimal(amount), method, null,
                method == PaymentMethod.CASH ? null : "https://example.test/slip.png"));
        em.flush();
    }

    @Test
    void aRefund_goesBackFromTheAccountsTheMoneyCameInto() {
        var before = accountBalances();
        OrderResponse order = shippedOrder(2);
        pay(order, "500.00", PaymentMethod.CASH);
        pay(order, "1500.00", PaymentMethod.BANK_TRANSFER);

        move(order, DeliveryStatus.FAILED, null);
        move(order, DeliveryStatus.FAILED_PERMANENT, RefundChoice.REFUND);

        assertThat(change(before, "Cash in hand")).isEqualByComparingTo("0");
        assertThat(change(before, "Main bank account")).isEqualByComparingTo("0");
    }

    @Test
    void refundsInSteps_neverTakeMoreFromAnAccountThanItReceived() {
        var before = accountBalances();
        OrderResponse order = shippedOrder(2);
        pay(order, "500.00", PaymentMethod.CASH);
        pay(order, "1500.00", PaymentMethod.BANK_TRANSFER);
        var delivered = orderRepository.findById(order.getId()).orElseThrow();
        delivered.setStatus(OrderStatus.DELIVERED);
        var line = delivered.getItems().get(0).getId();

        for (int i = 0; i < 2; i++) {
            orders.returnOrder(order.getId(), new ReturnOrderItemRequest(
                    List.of(new ReturnItemRequest(line, BigDecimal.ONE)), RefundChoice.REFUND, null));
            em.flush();
        }

        assertThat(change(before, "Cash in hand")).isEqualByComparingTo("0");
        assertThat(change(before, "Main bank account")).isEqualByComparingTo("0");
    }

    @Test
    void aRetriedDelivery_keepsTheFailedAttemptInTheReports() {
        OrderResponse order = shippedOrder(1);
        move(order, DeliveryStatus.FAILED, null);
        move(order, DeliveryStatus.PENDING, null);

        assertThat(reasonCount()).isEqualTo(1);
        assertThat(driverFails()).isEqualTo(1);
    }

    @Test
    void theListSaysWhenADeliveryFailed_untilItIsRetried() {
        var before = java.time.LocalDateTime.now().minusMinutes(1);
        OrderResponse order = shippedOrder(1);
        move(order, DeliveryStatus.FAILED, null);
        assertThat(listed(order, DeliveryStatus.FAILED).getFailedAt()).isAfter(before);

        move(order, DeliveryStatus.PENDING, null);
        assertThat(listed(order, DeliveryStatus.PENDING).getFailedAt()).isNull();
    }

    private com.ebee.delivery.dto.DeliveryResponse listed(OrderResponse order, DeliveryStatus status) {
        return deliveries.getDeliveriesPaginated(status, null, null, null,
                        org.springframework.data.domain.PageRequest.of(0, 200, org.springframework.data.domain.Sort.by("createdAt").descending()))
                .getContent().stream().filter(d -> d.getOrderId().equals(order.getId())).findFirst().orElseThrow();
    }

    @Test
    void theDeliveryRate_leavesOutParcelsStillOnTheRoad() {
        shippedOrder(1);
        OrderResponse failed = shippedOrder(1);
        move(failed, DeliveryStatus.FAILED, null);
        OrderResponse done = shippedOrder(1);
        orderRepository.findById(done.getId()).orElseThrow().setDeliveryStatus(DeliveryStatus.DELIVERED);
        em.flush();

        assertThat(reports.getByDriver(today())).filteredOn(r -> r.getDriverId().equals(driverUser.getId()))
                .singleElement().satisfies(r -> {
                    assertThat(r.getTotalDeliveries()).isEqualTo(3);
                    assertThat(r.getSuccessRate()).isEqualTo(50.0);
                });
    }

    @Test
    void aPermanentFailure_countsOnceAgainstTheDriver() {
        OrderResponse order = shippedOrder(1);
        move(order, DeliveryStatus.FAILED, null);
        move(order, DeliveryStatus.FAILED_PERMANENT, null);

        assertThat(driverFails()).isEqualTo(1);
        assertThat(reasonCount()).isEqualTo(1);
        signInAs(driverUser);
        assertThat(driverApp.getMyStats().getTotalDeliveriesFailed()).isEqualTo(1);
    }

    @Test
    void aSuspendedDriversFailedOrder_canBeClosed_andTheyStaySuspended() {
        OrderResponse order = shippedOrder(1);
        move(order, DeliveryStatus.FAILED, null);
        driver.setAvailability(DriverAvailability.SUSPENDED);
        driverRepository.saveAndFlush(driver);

        move(order, DeliveryStatus.FAILED_PERMANENT, null);

        assertThat(driverRepository.findById(driver.getId()).orElseThrow().getAvailability())
                .isEqualTo(DriverAvailability.SUSPENDED);
    }

    @Test
    void aPermanentFailure_announcesTheOrderStatusChange() {
        OrderResponse order = shippedOrder(1);
        move(order, DeliveryStatus.FAILED, null);
        events.clear();

        move(order, DeliveryStatus.FAILED_PERMANENT, null);

        assertThat(events.stream(OrderStatusChangedEvent.class)).hasSize(1);
    }

    @Test
    void anOrderReleasedAfterAFailedDelivery_canBeCancelled() {
        OrderResponse order = shippedOrder(2);
        move(order, DeliveryStatus.FAILED, null);
        move(order, DeliveryStatus.PENDING, null);

        OrderResponse cancelled = orders.cancelOrder(order.getId(),
                new OrderSettlementRequest(RefundChoice.REFUND, null));

        assertThat(cancelled.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.getDeliveryStatus()).isEqualTo(DeliveryStatus.FAILED_PERMANENT);
        assertThat(inventory.getAvailableStock(oil.getId())).isEqualByComparingTo("10");
        assertThat(driverFails()).isEqualTo(1);
    }

    @Test
    void aShippedOrderThatNeverFailed_stillCannotBeCancelled() {
        OrderResponse order = shippedOrder(1);

        assertThatThrownBy(() -> orders.cancelOrder(order.getId(),
                new OrderSettlementRequest(RefundChoice.REFUND, null)))
                .hasMessageContaining("Cannot cancel a shipped order");
    }
}
