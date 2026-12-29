package com.ebee.finance.service;

import com.ebee.agent.entity.Agent;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.finance.dto.BalanceSheet;
import com.ebee.inventory.controller.InventoryController;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.ReturnItemRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.service.OrderService;
import com.ebee.payout.service.PayoutService;
import com.ebee.product.entity.Product;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.ReceiveOrderRequest;
import com.ebee.purchase.dto.ReturnItemsRequest;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.service.PurchaseOrderService;
import com.ebee.report.service.FinancialReportService;
import com.ebee.report.dto.PeriodRange;
import com.ebee.stock.dto.StockRequest;
import com.ebee.stock.enums.StockMovementType;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.support.RealDatabaseTest;
import jakarta.persistence.EntityManager;
import jakarta.validation.Validator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What leaves or enters stock and what the profit says about it are the same amount. */
@Transactional
class StockAndProfitAgreeTest extends RealDatabaseTest {

    @Autowired private FinancialStatementService statements;
    @Autowired private FinancialReportService reports;
    @Autowired private InventoryService inventory;
    @Autowired private InventoryController stockWindow;
    @Autowired private OrderService orders;
    @Autowired private PurchaseOrderService purchaseOrders;
    @Autowired private SupplierRepository suppliers;
    @Autowired private CommissionRepository commissions;
    @Autowired private PayoutService payouts;
    @Autowired private Validator validator;
    @Autowired private EntityManager em;

    private Agent agent;
    private Customer customer;
    private Product oil;
    private BalanceSheet start;
    private BigDecimal lossesAtStart;
    private BigDecimal costAtStart;

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @BeforeEach
    void setUpData() {
        ensureDefaultCommissionRate();
        agent = agent();
        customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        oil = product("1000.00");
        em.flush();
        start = statements.balanceSheet(LocalDate.now());
        lossesAtStart = losses();
        costAtStart = costOfGoods();
    }

    private PeriodRange thisDay() {
        return new PeriodRange(LocalDate.now(), LocalDate.now());
    }

    private BigDecimal losses() {
        em.flush();
        return reports.getProfitLoss(thisDay()).getStockLosses();
    }

    private BigDecimal costOfGoods() {
        em.flush();
        return reports.getProfitLoss(thisDay()).getTotalCostPrice();
    }

    private void assertBooksStillAgree(String step) {
        em.flush();
        assertThat(statements.balanceSheet(LocalDate.now()).equityCheck().difference()
                .subtract(start.equityCheck().difference())).as("difference after " + step).isEqualByComparingTo("0");
    }

    private UUID buy(String quantity, String unitCost) {
        Supplier s = new Supplier();
        s.setName("Supplier " + UUID.randomUUID());
        s.setPhone("0112345678");
        s.setCountry("Sri Lanka");
        s = suppliers.save(s);
        var po = purchaseOrders.createOrder(new PurchaseOrderRequest(s.getId(), "test",
                List.of(new PurchaseOrderItemRequest(oil.getId(), bd(quantity), bd(unitCost), null)),
                PurchasePaymentMethod.CREDIT, null, null, null), admin.getId());
        purchaseOrders.receiveOrder(po.id(), new ReceiveOrderRequest(List.of(
                new ReceiveOrderRequest.ItemReceipt(po.items().get(0).id(), bd(quantity)))));
        return po.id();
    }

    private UUID sell(int quantity, String paid) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(oil.getItemCode());
        item.setQuantity(BigDecimal.valueOf(quantity));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.CASH);
        request.setPaidAmount(bd(paid));
        request.setItems(List.of(item));
        return orders.createOrder(request).getId();
    }

    private void takeBack(Order order, String quantity) {
        orders.returnOrder(order.getId(), new ReturnOrderItemRequest(
                List.of(new ReturnItemRequest(order.getItems().get(0).getId(), bd(quantity))), RefundChoice.REFUND, null));
    }

    private Order delivered(UUID id) {
        Order order = orderRepository.findById(id).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        return orderRepository.saveAndFlush(order);
    }

    private StockRequest window(StockMovementType type, String change) {
        StockRequest r = new StockRequest();
        r.setProductId(oil.getId());
        r.setMovementType(type);
        r.setQuantityChange(bd(change));
        r.setNotes("Broken jars");
        return r;
    }

    @Test
    void aPartReturnTakesBackTheCostOfTheBatchItCameFrom() {
        buy("2", "600.00");
        buy("4", "700.55");
        Order order = delivered(sell(3, "3000.00"));   // two at 600.00, one at 700.55
        assertBooksStillAgree("a sale from two batches");

        takeBack(order, "1");
        assertBooksStillAgree("a part return");
        assertThat(costOfGoods().subtract(costAtStart)).as("two at 600.00 stay sold").isEqualByComparingTo("1200.00");

        takeBack(order, "1");
        takeBack(order, "1");
        assertBooksStillAgree("everything returned");
        assertThat(costOfGoods().subtract(costAtStart)).isEqualByComparingTo("0");
    }

    @Test
    void aReturnIsInThousandthsAtMostAndLeavesNoCents() {
        buy("10", "600.00");
        Order order = delivered(sell(2, "2000.00"));
        var request = new ReturnOrderItemRequest(List.of(
                new ReturnItemRequest(order.getItems().get(0).getId(), bd("1.3333"))), RefundChoice.REFUND, null);

        assertThat(validator.validate(request)).as("checked at the door").isNotEmpty();
        assertThatThrownBy(() -> orders.returnOrder(order.getId(), request)).hasMessageContaining("3 decimals");

        order.getItems().get(0).setUnitPrice(bd("999.99"));
        order.getItems().get(0).setSubtotal(bd("1999.98"));
        order.setTotalAmount(bd("1999.98"));
        orderRepository.saveAndFlush(order);
        takeBack(order, "0.5");
        takeBack(order, "0.5");
        takeBack(order, "0.5");
        takeBack(order, "0.5");
        assertThat(orderRepository.findById(order.getId()).orElseThrow().getTotalAmount()).isEqualByComparingTo("0");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.RETURNED);
    }

    @Test
    void returningToTheSupplierAfterTheBatchIsUsedUpBooksTheDifference() {
        UUID po = buy("5", "300.00");
        sell(5, "5000.00");                 // uses the 300.00 batch up
        buy("5", "100.00");
        assertBooksStillAgree("two purchases and a sale");

        var line = purchaseOrders.getOrder(po).items().get(0).id();
        purchaseOrders.returnItems(po, new ReturnItemsRequest(List.of(new ReturnItemsRequest.ItemReturn(line, bd("2"))), "Bad"));

        // The supplier takes 600.00 off, 200.00 of stock leaves: the goods sold cost 400.00 less.
        assertBooksStillAgree("a return to the supplier");
        assertThat(costOfGoods().subtract(costAtStart)).isEqualByComparingTo("1100.00");
    }

    @Test
    void expiredGoodsCanGoBackToTheSupplier() {
        oil.setTracksExpiry(true);
        oil.setShelfLifeDays(90);
        oil = productRepository.saveAndFlush(oil);
        UUID po = buy("4", "300.00");
        em.flush();
        em.createQuery("UPDATE InventoryLayer l SET l.expiryDate = :d WHERE l.inventory.id IN "
                + "(SELECT i.id FROM Inventory i WHERE i.product.id = :p)")
                .setParameter("d", LocalDate.now().minusDays(1)).setParameter("p", oil.getId()).executeUpdate();
        em.clear();

        var line = purchaseOrders.getOrder(po).items().get(0).id();
        purchaseOrders.returnItems(po, new ReturnItemsRequest(List.of(new ReturnItemsRequest.ItemReturn(line, bd("4"))), "Expired"));
        assertThat(inventory.getInventoryByProductId(oil.getId()).getQuantity()).isEqualByComparingTo("0");
        assertBooksStillAgree("expired goods sent back");
    }

    @Test
    void stockTakenOutOnTheProductPageIsALossInTheProfit() {
        buy("10", "600.00");
        stockWindow.adjustStock(window(StockMovementType.DAMAGE, "-2"));
        stockWindow.adjustStock(window(StockMovementType.OUT, "-1"));
        stockWindow.adjustStock(window(StockMovementType.RETURN, "-1"));

        assertThat(losses().subtract(lossesAtStart)).isEqualByComparingTo("2400.00");
        assertThat(inventory.getInventoryByProductId(oil.getId()).getQuantity()).isEqualByComparingTo("6");
        assertBooksStillAgree("stock taken out by hand");
    }

    @Test
    void aStockTypeOnlyGoesItsOwnWay() {
        buy("10", "600.00");
        assertThatThrownBy(() -> stockWindow.adjustStock(window(StockMovementType.OUT, "2"))).hasMessageContaining("takes stock out");
        assertThatThrownBy(() -> stockWindow.adjustStock(window(StockMovementType.IN, "-2"))).hasMessageContaining("adds stock");
        assertThatThrownBy(() -> stockWindow.adjustStock(window(StockMovementType.PURCHASE, "2"))).hasMessageContaining("purchase order");
        assertBooksStillAgree("refused changes");
    }

    @Test
    void aPayoutStatementCanBeClosedAfterOneOfItsOrdersCameBack() {
        Commission paid = commissions.save(Commission.builder().agent(agent).order(order(agent, customer, "10000.00"))
                .orderAmount(bd("10000.00")).commissionRate(bd("7.5")).commissionAmount(bd("750.00")).paidAmount(bd("750.00"))
                .status(CommissionStatus.PAID).approvedAt(LocalDateTime.now().minusDays(20)).paidAt(LocalDateTime.now()).build());
        UUID statement = payouts.createBatchPayouts(List.of(agent.getId())).get(0).getId();
        paid.setStatus(CommissionStatus.CANCELLED);   // the order was returned; the agent owes it back
        commissions.saveAndFlush(paid);

        assertThat(payouts.processPayout(statement).getStatus().toString()).isEqualTo("PROCESSED");
    }
}
