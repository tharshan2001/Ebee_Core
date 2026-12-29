package com.ebee.report.service;

import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.repository.OrderItemRepository;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.report.dto.PeriodRange;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Months are set in 1999, where no other test's orders can fall. */
@Transactional
class ReportFiguresTest extends RealDatabaseTest {

    private static final PeriodRange JANUARY = new PeriodRange(LocalDate.of(1999, 1, 1), LocalDate.of(1999, 1, 31));
    private static final PeriodRange FEBRUARY = new PeriodRange(LocalDate.of(1999, 2, 1), LocalDate.of(1999, 2, 28));

    @Autowired private OrderService orders;
    @Autowired private InventoryService inventory;
    @Autowired private SalesReportService sales;
    @Autowired private OrderReportService orderReports;
    @Autowired private OrderItemRepository orderItems;
    @Autowired private ProductReportService products;
    @Autowired private InventoryReportService stockReports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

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

    private OrderResponse soldOn(String day) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(oil.getItemCode());
        item.setQuantity(BigDecimal.valueOf(2));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.COD);
        request.setItems(List.of(item));
        OrderResponse order = orders.createOrder(request);
        entityManager.flush();
        jdbc.update("UPDATE orders SET created_at = CAST(? AS timestamp) WHERE id = ?", day + " 10:00:00", order.getId());
        return order;
    }

    private void assertSales(PeriodRange month, String revenue, long count, String cost) {
        var summary = sales.getSummary(month);
        assertThat(summary.getTotalRevenue()).isEqualByComparingTo(revenue);
        assertThat(summary.getTotalOrders()).isEqualTo(count);
        assertThat(orderItems.sumCostOfGoodsSold(month.startDate().atStartOfDay(), month.endDate().plusDays(1).atStartOfDay()))
                .isEqualByComparingTo(cost);
    }

    @Test
    void returningEverythingLaterLeavesTheMonthOfSaleAlone() {
        OrderResponse order = soldOn("1999-01-15");
        orderRepository.findById(order.getId()).orElseThrow().setStatus(OrderStatus.DELIVERED);
        entityManager.flush();
        entityManager.clear();

        orders.returnOrder(order.getId(), new ReturnOrderItemRequest(null, RefundChoice.REFUND, "Damaged"));
        entityManager.flush();
        jdbc.update("UPDATE order_returns SET created_at = CAST('1999-02-10 10:00:00' AS timestamp) WHERE order_id = ?", order.getId());
        assertThat(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, order.getId())).isEqualTo("RETURNED");

        assertSales(JANUARY, "2000.00", 1, "1200.00");
        assertSales(FEBRUARY, "-2000.00", 0, "-1200.00");
        assertThat(sales.getTrend(FEBRUARY, "monthly")).singleElement()
                .satisfies(m -> assertThat(m.getTotalRevenue()).isEqualByComparingTo("-2000.00"));
    }

    @Test
    void trendSourceAndTopCustomersLeaveVatOut() {
        OrderResponse order = soldOn("1999-01-15");
        jdbc.update("UPDATE orders SET total_amount = 2360, tax_total = 360 WHERE id = ?", order.getId());

        assertThat(sales.getTrend(JANUARY, "monthly")).singleElement()
                .satisfies(m -> assertThat(m.getTotalRevenue()).isEqualByComparingTo("2000.00"));
        assertThat(sales.getBySource(JANUARY).getAgent().getTotalRevenue()).isEqualByComparingTo("2000.00");
        assertThat(orderReports.getTopCustomers(JANUARY, 10)).singleElement()
                .satisfies(c -> assertThat(c.getTotalSpent()).isEqualByComparingTo("2000.00"));
    }

    @Test
    void theWeeklyTrendAddsUpEachWeek() {
        soldOn("1999-01-18");
        soldOn("1999-01-20");

        assertThat(sales.getTrend(JANUARY, "daily")).hasSize(2);
        assertThat(sales.getTrend(JANUARY, "weekly")).singleElement().satisfies(week -> {
            assertThat(week.getPeriod()).isEqualTo(LocalDate.of(1999, 1, 18));
            assertThat(week.getTotalOrders()).isEqualTo(2);
            assertThat(week.getTotalRevenue()).isEqualByComparingTo("4000.00");
        });
    }

    @Test
    void categorySalesCountOnlySalesOfThePeriod() {
        soldOn("1999-01-15");
        soldOn("1999-02-10");
        OrderResponse cancelled = soldOn("1999-01-20");
        jdbc.update("UPDATE orders SET status = 'CANCELLED' WHERE id = ?", cancelled.getId());

        assertThat(products.getByCategory(JANUARY)).filteredOn(c -> "Test".equals(c.getCategory()))
                .singleElement().satisfies(c -> {
                    assertThat(c.getQuantitySold()).isEqualByComparingTo("2");
                    assertThat(c.getRevenue()).isEqualByComparingTo("2000.00");
                });
    }

    @Test
    void lowStockIsWhatIsLeftToSell_andSaysSinceWhen() {
        long lowBefore = stockReports.getSummary().getLowStockCount();
        // Eight are free, once two are promised to an order.
        jdbc.update("UPDATE inventory SET reorder_level = 8 WHERE product_id = ?", oil.getId());
        entityManager.clear();
        assertThat(lowRow()).isEmpty();

        soldOn("1999-01-15");
        entityManager.flush();
        jdbc.update("UPDATE stock SET created_at = CAST('1999-01-10 09:00:00' AS timestamp) WHERE quantity_after > 8 "
                + "AND COALESCE(reserved_quantity_after, 0) = 0 AND inventory_id IN (SELECT id FROM inventory WHERE product_id = ?)", oil.getId());
        jdbc.update("UPDATE stock SET created_at = CAST('1999-01-15 10:00:00' AS timestamp) WHERE created_at > '2000-01-01' "
                + "AND inventory_id IN (SELECT id FROM inventory WHERE product_id = ?)", oil.getId());
        entityManager.clear();

        assertThat(lowRow()).singleElement().satisfies(row -> {
            assertThat(row.getCurrentStock()).isEqualByComparingTo("8");
            assertThat(row.getLowSince()).isEqualTo(java.time.LocalDateTime.of(1999, 1, 15, 10, 0));
        });
        assertThat(stockReports.getSummary().getLowStockCount()).isEqualTo(lowBefore + 1);
    }

    private List<com.ebee.report.dto.LowStockReport> lowRow() {
        return stockReports.getLowStock().stream().filter(r -> oil.getId().equals(r.getProductId())).toList();
    }
}
