package com.ebee.finance.service;

import com.ebee.adjustment.dto.AdjustmentDtos.CreateRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Direction;
import com.ebee.adjustment.dto.AdjustmentDtos.LineRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Type;
import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.dto.AdjustOutstandingRequest;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.service.CustomerAccountService;
import com.ebee.expense.dto.ExpenseRequest;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.dto.BalanceSheet;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.inventory.dto.LotInfo;
import com.ebee.inventory.service.InventoryService;
import com.ebee.inventory.service.StockValuation;
import com.ebee.location.dto.StockTransferRequest;
import com.ebee.location.entity.Location;
import com.ebee.location.repository.LocationRepository;
import com.ebee.location.service.LocationService;
import com.ebee.location.service.StockTransferService;
import com.ebee.order.dto.GiveDiscountRequest;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.ReturnItemRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.service.OrderDiscountService;
import com.ebee.order.service.OrderService;
import com.ebee.product.entity.Product;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.ReceiveOrderRequest;
import com.ebee.purchase.dto.ReturnItemsRequest;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.purchase.service.PurchaseOrderService;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.support.RealDatabaseTest;
import com.ebee.production.dto.ProductionDtos.IngredientInput;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import com.ebee.production.service.ProductionService;
import com.ebee.production.service.RecipeService;
import com.ebee.tax.dto.BusinessSettingsRequest;
import com.ebee.tax.dto.TaxRateRequest;
import com.ebee.tax.service.TaxService;
import jakarta.persistence.EntityManager;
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

/**
 * The balance sheet against the real services: stock on a past date, and equity checked against the profit.
 * Everything is compared with the figures before the test, so rows already in the database don't matter.
 */
@Transactional
class BalanceSheetIntegrationTest extends RealDatabaseTest {

    @Autowired private FinancialStatementService statements;
    @Autowired private StockValuation valuation;
    @Autowired private InventoryService inventory;
    @Autowired private StockAdjustmentService adjustments;
    @Autowired private StockTransferService transfers;
    @Autowired private LocationService locations;
    @Autowired private LocationRepository locationRepository;
    @Autowired private OrderService orders;
    @Autowired private OrderDiscountService discounts;
    @Autowired private PurchaseOrderService purchaseOrders;
    @Autowired private SupplierRepository suppliers;
    @Autowired private CustomerAccountService customerAccounts;
    @Autowired private ExpenseService expenses;
    @Autowired private MoneyAccountService money;
    @Autowired private TaxService taxes;
    @Autowired private RecipeService recipes;
    @Autowired private ProductionService production;
    @Autowired private EntityManager em;

    private Agent agent;
    private Customer customer;
    private Product oil;
    private BalanceSheet start;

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
        start = today();
    }

    private BalanceSheet today() {
        em.flush();
        return statements.balanceSheet(LocalDate.now());
    }

    /** What this test added to the figure. */
    private void assertStockUp(String amount) {
        assertThat(today().stockAtCost().subtract(start.stockAtCost())).as("stock").isEqualByComparingTo(amount);
    }

    private void assertBooksStillAgree(String step) {
        assertThat(today().equityCheck().difference().subtract(start.equityCheck().difference()))
                .as("difference after " + step).isEqualByComparingTo("0");
    }

    /** Buys at two prices from a new supplier on credit; returns the purchase order. */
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

    @Test
    void stockOnAPastDateIsWhatWasThereThen() {
        LocalDateTime midnight = LocalDate.now().atStartOfDay();
        BigDecimal yesterday = valuation.valueBefore(midnight);
        BigDecimal before = valuation.valueBefore(LocalDateTime.now().plusDays(1));

        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(bd("10")), List.of(bd("600.00")), List.of("a"));
        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(bd("10")), List.of(bd("700.55")), List.of("b"));
        em.flush();
        LocalDateTime bought = LocalDateTime.now();
        sell(12, "12000.00");   // ten at 600 and two at 700.55
        inventory.addStock(null, com.ebee.stock.enums.StockMovementType.RETURN, List.of(oil.getId()), List.of(bd("1.5")),
                List.of(bd("633.3333")), List.of("c"));   // kept at 633.33
        em.flush();

        assertThat(valuation.valueBefore(midnight)).isEqualByComparingTo(yesterday);
        assertThat(valuation.valueBefore(bought).subtract(before)).isEqualByComparingTo("13005.50");
        assertThat(valuation.valueBefore(LocalDateTime.now().plusDays(1)).subtract(before))
                .isEqualByComparingTo("6554.395");   // 8 x 700.55 + 1.5 x 633.33
        assertThat(statements.balanceSheet(LocalDate.now().minusDays(1)).stockAtCost())
                .isEqualByComparingTo(yesterday.setScale(2, java.math.RoundingMode.HALF_UP));
    }

    @Test
    void stockMovedWithNoRecordedCostIsMarkedAsAnEstimate() {
        LocalDateTime midnight = LocalDate.now().atStartOfDay();
        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(bd("4")), List.of(bd("600.00")), List.of("a"));
        em.flush();
        BigDecimal exact = valuation.valueBefore(midnight);

        em.createQuery("UPDATE Stock s SET s.costValue = NULL WHERE s.inventory.id IN "
                + "(SELECT i.id FROM Inventory i WHERE i.product.id = :p)").setParameter("p", oil.getId()).executeUpdate();

        assertThat(valuation.isEstimatedBefore(midnight)).isTrue();
        assertThat(valuation.isEstimatedBefore(LocalDateTime.now().plusDays(1))).isFalse();
        assertThat(valuation.valueBefore(midnight)).isEqualByComparingTo(exact);   // average cost, here the same
    }

    @Test
    void goodsOnTheWayBetweenLocationsAreStillStock() {
        inventory.recordPurchaseStocks(null, List.of(oil.getId()), List.of(bd("10")), List.of(bd("600.00")), List.of("a"));
        Location shop = locationRepository.save(new Location("S" + suffix, "Shop " + suffix, Location.Type.values()[0]));
        start = today();

        var transfer = transfers.create(new StockTransferRequest(locations.defaultLocation().getId(), shop.getId(),
                List.of(new StockTransferRequest.Item(oil.getId(), bd("4"))), null));
        transfers.dispatch(transfer.getId());
        assertStockUp("0");
        transfers.receive(transfer.getId());
        assertStockUp("0");
        assertBooksStillAgree("a transfer");
    }

    @Test
    void equityAgreesWithTheProfitThroughEverydayBusiness() {
        UUID cash = money.getDefaults().get("CASH");
        money.ownerMovement(cash, AccountTransaction.Direction.IN, bd("50000"), LocalDate.now(), "capital");
        money.ownerMovement(cash, AccountTransaction.Direction.OUT, bd("2000"), LocalDate.now(), "drawings");
        assertBooksStillAgree("owner money");

        UUID po = buy("20", "600.00");
        assertBooksStillAgree("a purchase");
        var line = purchaseOrders.getOrder(po).items().get(0).id();
        purchaseOrders.returnItems(po, new ReturnItemsRequest(List.of(new ReturnItemsRequest.ItemReturn(line, bd("2"))), "Damaged"));
        assertBooksStillAgree("a return to the supplier");

        UUID sold = sell(5, "3000.00");
        assertBooksStillAgree("a part-paid sale");
        Order order = orderRepository.findById(sold).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        discounts.giveDiscount(sold, new GiveDiscountRequest(bd("500"), "Regular"));
        assertBooksStillAgree("a bill discount");
        orders.returnOrder(sold, new ReturnOrderItemRequest(
                List.of(new ReturnItemRequest(order.getItems().get(0).getId(), bd("3"))), RefundChoice.REFUND, null));
        assertBooksStillAgree("a return with a refund");

        UUID cancelled = sell(2, "2000.00");
        orders.cancelOrder(cancelled, new OrderSettlementRequest(RefundChoice.CREDIT_ADVANCE, "Changed mind"));
        assertBooksStillAgree("a cancelled order kept as an advance");

        ExpenseRequest rent = new ExpenseRequest();
        rent.setCategory(ExpenseCategory.OTHER);
        rent.setAmount(bd("1500"));
        rent.setDescription("Rent");
        rent.setDateIncurred(LocalDate.now());
        // Submitted by someone else, then approved by the admin.
        signInAsNewUser(com.ebee.user.enums.RoleType.ADMIN);
        UUID expense = expenses.createExpense(rent, null).getId();
        signInAs(admin);
        if (!"APPROVED".equals(expenses.getExpenseById(expense).getStatus().name())) {
            expenses.approveExpense(expense);
        }
        assertBooksStillAgree("an expense");

        adjustments.create(new CreateRequest(null, null, Type.ABNORMAL, "Leak", null,
                List.of(new LineRequest(oil.getId(), Direction.DECREASE, bd("1.5"), null, null, null))));
        adjustments.create(new CreateRequest(null, null, Type.NORMAL, "Count", null,
                List.of(new LineRequest(oil.getId(), Direction.INCREASE, bd("1"), bd("610"), null, null))));
        assertBooksStillAgree("a loss and a count correction");

        customerAccounts.manualAdjustOutstanding(customer.getId(),
                new AdjustOutstandingRequest(bd("750"), LocalDate.now(), "Old book"));
        assertBooksStillAgree("a balance added by hand");
    }

    @Test
    void vatIsNeitherProfitNorEquity() {
        taxes.updateSettings(new BusinessSettingsRequest(true, "123456789-7000", false));
        oil.setTaxRateId(taxes.createRate(new TaxRateRequest("VAT " + suffix, bd("18"), true)).getId());
        oil = productRepository.saveAndFlush(oil);

        buy("20", "600.00");
        assertThat(today().vatRefundable().subtract(today().vatPayable())
                .subtract(start.vatRefundable().subtract(start.vatPayable()))).isEqualByComparingTo("2160");
        assertBooksStillAgree("a purchase with VAT");
        UUID sold = sell(3, "1000.00");
        assertBooksStillAgree("a sale with VAT");
        Order order = orderRepository.findById(sold).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
        orders.returnOrder(sold, new ReturnOrderItemRequest(
                List.of(new ReturnItemRequest(order.getItems().get(0).getId(), bd("1"))), RefundChoice.REFUND, null));
        assertBooksStillAgree("a return with VAT");
    }

    @Test
    void labourAddedToMadeGoodsIsExplained() {
        buy("10", "600.00");
        Product paste = product("900.00");
        em.flush();
        UUID recipe = recipes.create(new RecipeRequest(paste.getId(), bd("4"), bd("200"), null, true,
                List.of(new IngredientInput(oil.getId(), bd("2"), BigDecimal.ZERO)))).id();
        production.create(new RunRequest(recipe, bd("1"), null, LocalDate.now(), bd("4"), null, null,
                LocalDate.now().plusDays(90), null, null));

        assertStockUp("6200");   // 10 x 600, and 200 of labour
        assertBooksStillAgree("a production run");
        assertThat(today().equityCheck().stockCorrections().subtract(start.equityCheck().stockCorrections()))
                .isEqualByComparingTo("200");
    }

    @Test
    void openingStockIsNotAMistake() {
        inventory.addOpeningStock(null, List.of(oil.getId()), List.of(bd("7")), List.of(bd("250.00")),
                List.of(LotInfo.NONE), List.of("Opening"));
        assertStockUp("1750");
        assertBooksStillAgree("opening stock");
    }

    @Test
    void moneyThatReachedNoAccountShowsAsADifference() {
        inventory.addOpeningStock(null, List.of(oil.getId()), List.of(bd("7")), List.of(bd("250.00")),
                List.of(LotInfo.NONE), List.of("Opening"));
        sell(2, "2000.00");
        em.flush();
        em.createQuery("DELETE FROM AccountTransaction t WHERE t.referenceType = 'PAYMENT' AND t.amount = 2000 "
                + "AND t.recordedBy = :me").setParameter("me", admin.getId()).executeUpdate();

        // The customer's account says 2,000 was paid, but no cash or bank account has it any more.
        assertThat(today().equityCheck().difference().subtract(start.equityCheck().difference()))
                .isEqualByComparingTo("-2000");
    }

    @Test
    void aPastDateHasNoEquityCheck() {
        assertThat(statements.balanceSheet(LocalDate.now().minusDays(1)).equityCheck()).isNull();
    }
}
