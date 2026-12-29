package com.ebee.order.service;

import com.ebee.common.enums.District;
import com.ebee.common.port.StoragePort;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.driver.entity.Driver;
import com.ebee.driver.repository.DriverRepository;
import com.ebee.driver.service.DriverDeliveryService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.ReturnItemRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
import com.ebee.user.entity.User;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Orders cannot be marked paid, returned or numbered in ways that lose money, stock or the order.
 * Not @Transactional: each request is its own transaction, as in production.
 */
@RecordApplicationEvents
class OrderMoneyGuardsIntegrationTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private InventoryService inventory;
    @Autowired private DriverRepository drivers;
    @Autowired private DriverDeliveryService driverDeliveries;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private TransactionTemplate tx;
    @Autowired private ApplicationEvents events;
    @MockBean private StoragePort storage;

    private Customer buyer(UUID owner) {
        return tx.execute(status -> {
            Customer customer = customer();
            customer.setCreatedByUserId(owner);
            Address address = new Address();
            address.setDistrict(District.MN);
            address.setStreet("1 Road");
            address.setCountry("Sri Lanka");
            address.setCustomer(customer);
            customer.setAddress(address);
            return customerRepository.save(customer);
        });
    }

    private Product stocked() {
        Product product = product("1000.00");
        inventory.recordPurchaseStocks(null, List.of(product.getId()), List.of(BigDecimal.valueOf(50)),
                List.of(new BigDecimal("600.00")), List.of("Opening"));
        return product;
    }

    private static OrderRequest request(Customer customer, Product product, int quantity, PaymentMethod method, String paid) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(product.getItemCode());
        item.setQuantity(BigDecimal.valueOf(quantity));
        OrderRequest request = new OrderRequest();
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(method);
        request.setItems(List.of(item));
        request.setPaidAmount(paid == null ? null : new BigDecimal(paid));
        return request;
    }

    @Test
    void anAgentCannotMarkAnOrderPaidWithoutSayingHow() {
        ensureDefaultCommissionRate();
        var agent = agent();
        Customer customer = buyer(agent.getUser().getId());
        Product product = stocked();
        signInAs(agent.getUser());

        assertThatThrownBy(() -> orders.createOrder(request(customer, product, 1, PaymentMethod.DISCOUNT, "1000.00")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Give discount");
        assertThatThrownBy(() -> orders.createOrder(request(customer, product, 1, PaymentMethod.CREDIT, "1000.00")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("how the money was paid");

        assertThat(orders.createOrder(request(customer, product, 1, PaymentMethod.CREDIT, null)).getPaymentStatus())
                .isEqualTo(PaymentStatus.UNPAID);
        assertThat(inventory.getAvailableStock(product.getId())).isEqualByComparingTo("49");
    }

    @Test
    void aLineListedTwiceCannotReturnMoreThanWasSold() {
        Product product = stocked();
        OrderResponse order = orders.createOrder(request(buyer(null), product, 2, PaymentMethod.CASH, "2000.00"));
        jdbc.update("UPDATE orders SET status = 'DELIVERED' WHERE id = ?", order.getId());
        UUID line = jdbc.queryForObject("SELECT id FROM order_items WHERE order_id = ?", UUID.class, order.getId());

        assertThatThrownBy(() -> orders.returnOrder(order.getId(), returning(line, 2, 2)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Cannot return");
        assertThat(inventory.getAvailableStock(product.getId())).isEqualByComparingTo("48");

        orders.returnOrder(order.getId(), returning(line, 1, 1));
        assertThat(inventory.getAvailableStock(product.getId())).isEqualByComparingTo("50");
    }

    private static ReturnOrderItemRequest returning(UUID line, int... quantities) {
        List<ReturnItemRequest> items = new ArrayList<>();
        for (int quantity : quantities) {
            items.add(new ReturnItemRequest(line, BigDecimal.valueOf(quantity)));
        }
        return new ReturnOrderItemRequest(items, RefundChoice.REFUND, null);
    }

    @Test
    void ordersPlacedAtTheSameMomentAllGoThrough() throws Exception {
        int count = 4;
        List<OrderRequest> requests = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            requests.add(request(buyer(null), stocked(), 1, PaymentMethod.COD, null));
        }
        ExecutorService pool = Executors.newFixedThreadPool(count);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> placed = new ArrayList<>();
        for (OrderRequest request : requests) {
            placed.add(pool.submit(() -> {
                signInAs(admin);
                start.await();
                return orders.createOrder(request).getOrderNumber();
            }));
        }
        start.countDown();
        List<String> numbers = new ArrayList<>();
        for (Future<String> each : placed) {
            numbers.add(each.get());
        }
        pool.shutdown();

        assertThat(numbers).hasSize(count).doesNotHaveDuplicates();
    }

    @Test
    void afterOrder999Comes1000And1001() {
        String day = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"));
        List<String> numbers = tx.execute(status -> {
            Customer customer = customer();
            List<String> next = new ArrayList<>();
            for (String existing : List.of("999", "1000")) {
                Order order = order(null, customer, "1.00");
                order.setOrderNumber("ML-D-" + day + "-" + existing);
                orderRepository.saveAndFlush(order);
                next.add(new OrderNumberService(orderRepository).generateOrderNumber(
                        District.ML, com.ebee.order.enums.OrderSource.DIRECT));
            }
            status.setRollbackOnly();
            return next;
        });
        assertThat(numbers).containsExactly("ML-D-" + day + "-1000", "ML-D-" + day + "-1001");
    }

    @Test
    void aDriverHandingOverACashOrderRecordsTheCashAndTellsTheCustomer() {
        OrderResponse order = orders.createOrder(request(buyer(null), stocked(), 1, PaymentMethod.COD, null));
        User driver = signInAsNewUser(RoleType.DRIVER);
        drivers.save(Driver.builder().user(driver).licenseNumber("L" + suffix).isActive(true).build());
        jdbc.update("UPDATE orders SET status = 'SHIPPED', delivery_status = 'IN_TRANSIT', delivery_assigned_to = ? WHERE id = ?",
                driver.getId(), order.getId());
        when(storage.uploadFile(any(), anyString(), anyString())).thenReturn("http://files/proof");
        var proof = new MockMultipartFile("photo", "a.png", "image/png", new byte[]{1});

        var done = driverDeliveries.completeDelivery(order.getId(), proof, proof, null, null, null);

        assertThat(done.getDeliveryStatus()).isEqualTo(DeliveryStatus.DELIVERED);
        Order saved = orderRepository.findById(order.getId()).orElseThrow();
        assertThat(saved.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(jdbc.queryForObject("SELECT SUM(t.amount) FROM account_transactions t JOIN payments p ON p.id = t.reference_id "
                + "WHERE p.order_id = ?", BigDecimal.class, order.getId())).isEqualByComparingTo("1000.00");
        assertThat(events.stream(OrderStatusChangedEvent.class)
                .filter(e -> e.getPreviousStatus() == OrderStatus.SHIPPED && e.getNewStatus() == OrderStatus.DELIVERED)).hasSize(1);
    }
}
