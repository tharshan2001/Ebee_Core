package com.ebee.order.service;

import com.ebee.agent.entity.Agent;
import com.ebee.customer.entity.Customer;
import com.ebee.order.dto.OrderResponse;
import com.ebee.export.service.ExportService;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The office's order search covers every order, not just the page on screen. */
@Transactional
class OrderSearchTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private ExportService exports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    private Customer customer;

    @BeforeEach
    void setUpData() {
        customer = customer();
        for (int i = 0; i < 12; i++) order(i, customer, null, OrderStatus.PENDING);
        entityManager.flush();
    }

    private Order order(int i, Customer buyer, Agent agent, OrderStatus status) {
        return orderRepository.save(Order.builder().orderNumber("S-" + suffix + "-" + i).customer(buyer).agent(agent)
                .orderSource(agent == null ? OrderSource.DIRECT : OrderSource.AGENT)
                .createdBy(admin).status(status).totalAmount(BigDecimal.TEN).build());
    }

    private Page<OrderResponse> find(String words, OrderStatus status, LocalDate from) {
        return orders.searchOrders(status, from, words, PageRequest.of(0, 10, Sort.by("createdAt").descending()));
    }

    @Test
    void findsAnOrderByNumberInAnyCase() {
        assertThat(find(("s-" + suffix + "-0").toUpperCase(), null, null).getContent())
                .singleElement().satisfies(o -> assertThat(o.getOrderNumber()).isEqualTo("S-" + suffix + "-0"));
    }

    @Test
    void findsByCustomerNameAndPhoneAndCountsEveryPage() {
        assertThat(find(" customer " + suffix + " ", null, null).getTotalElements()).isEqualTo(12);
        assertThat(find(customer.getPhoneNumber(), null, null).getTotalPages()).isEqualTo(2);
    }

    @Test
    void findsByAgentNameOnAnOrderWithoutACustomer() {
        Agent agent = agent();
        Order sold = order(50, null, agent, OrderStatus.PENDING);
        entityManager.flush();
        String name = agent.getUser().getFirstName() + " " + agent.getUser().getLastName();
        assertThat(find(name, null, null).getContent()).extracting(OrderResponse::getId).contains(sold.getId());
    }

    @Test
    void statusAndFirstDayNarrowTheSearch() {
        Order old = order(20, customer, null, OrderStatus.CANCELLED);
        entityManager.flush();
        jdbc.update("UPDATE orders SET created_at = CAST('1999-01-15 10:00:00' AS timestamp) WHERE id = ?", old.getId());
        assertThat(find(suffix, OrderStatus.CANCELLED, null).getTotalElements()).isEqualTo(1);
        assertThat(find(suffix, OrderStatus.CANCELLED, LocalDate.of(1999, 1, 15)).getTotalElements()).isEqualTo(1);
        assertThat(find(suffix, OrderStatus.CANCELLED, LocalDate.of(1999, 1, 16)).getTotalElements()).isZero();
    }

    @Test
    void wildcardCharactersAreOrdinaryText() {
        assertThat(find("S_" + suffix, null, null).getTotalElements()).isZero();
        assertThat(find("S%" + suffix, null, null).getTotalElements()).isZero();
        assertThat(find("!" + suffix, null, null).getTotalElements()).isZero();
    }

    @Test
    void theDownloadHoldsTheOrdersTheListShows() {
        Customer other = customer();
        other.setPhoneNumber2("0214567890");
        other.setLastName("Buyer");
        Agent agent = agent();
        Order sold = order(30, other, agent, OrderStatus.PENDING);
        sold.getItems().add(OrderItem.builder().order(sold).product(product("10")).quantity(BigDecimal.ONE)
                .unitPrice(BigDecimal.TEN).subtotal(BigDecimal.TEN).build());
        orderRepository.saveAndFlush(sold);

        String agentName = agent.getUser().getFirstName() + " " + agent.getUser().getLastName();
        for (String words : new String[]{suffix + "-30", "TEST BUYER", other.getPhoneNumber(), "0214567890", agentName, " "}) {
            assertThat(downloaded(words, null)).as(words).contains(sold.getOrderNumber());
        }
        for (String words : new String[]{"S_" + suffix, "S%" + suffix, "nobody " + suffix}) {
            assertThat(downloaded(words, null)).as(words).isEmpty();
        }
        assertThat(downloaded(suffix + "-30", LocalDate.now().plusDays(2))).isEmpty();
    }

    private List<Object> downloaded(String words, LocalDate from) {
        return exports.orders(from, null, null, words).rows().stream().map(r -> (Object) r.get(0)).toList();
    }
}
