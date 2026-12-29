package com.ebee.purchase.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.product.entity.Product;
import com.ebee.production.dto.ProductionDtos.IngredientInput;
import com.ebee.production.dto.ProductionDtos.RecipeRequest;
import com.ebee.production.dto.ProductionDtos.RunRequest;
import com.ebee.production.service.ProductionService;
import com.ebee.production.service.RecipeService;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.PurchaseOrderResponse;
import com.ebee.purchase.dto.PurchaseOrderUpdateRequest;
import com.ebee.purchase.dto.ReceiveOrderRequest;
import com.ebee.purchase.dto.RecordRefundRequest;
import com.ebee.purchase.dto.ReturnItemsRequest;
import com.ebee.purchase.enums.PurchaseOrderStatus;
import com.ebee.purchase.enums.PurchasePaymentMethod;
import com.ebee.supplier.entity.Supplier;
import com.ebee.supplier.repository.SupplierRepository;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Every purchase order can be brought to an end, and what it says we owe is what the supplier's account says. */
@Transactional
class PurchaseOrderFinishingTest extends RealDatabaseTest {

    @Autowired private PurchaseOrderService purchaseOrders;
    @Autowired private SupplierRepository suppliers;
    @Autowired private LedgerService ledger;
    @Autowired private RecipeService recipes;
    @Autowired private ProductionService production;

    private Supplier supplier;
    private Product honey;
    private Product wax;

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @BeforeEach
    void setUpData() {
        supplier = supplier("Mannar Bees " + suffix);
        honey = product("500.00");
        wax = product("300.00");
    }

    private Supplier supplier(String name) {
        Supplier s = new Supplier();
        s.setName(name);
        s.setPhone("0112345678");
        s.setCountry("Sri Lanka");
        return suppliers.save(s);
    }

    private static PurchaseOrderItemRequest line(Product p, String quantity) {
        return new PurchaseOrderItemRequest(p.getId(), bd(quantity), bd("100.00"), null);
    }

    private PurchaseOrderResponse order(PurchasePaymentMethod method, PurchaseOrderItemRequest... lines) {
        return purchaseOrders.createOrder(new PurchaseOrderRequest(supplier.getId(), "test", List.of(lines),
                method, null, null, null), admin.getId());
    }

    private static UUID itemOf(PurchaseOrderResponse po, Product p) {
        return po.items().stream().filter(i -> i.productId().equals(p.getId())).findFirst().orElseThrow().id();
    }

    private PurchaseOrderResponse receive(PurchaseOrderResponse po, Product p, String quantity) {
        return purchaseOrders.receiveOrder(po.id(), new ReceiveOrderRequest(List.of(
                new ReceiveOrderRequest.ItemReceipt(itemOf(po, p), bd(quantity)))));
    }

    private PurchaseOrderResponse sendBack(PurchaseOrderResponse po, Product p, String quantity) {
        return purchaseOrders.returnItems(po.id(), new ReturnItemsRequest(List.of(
                new ReturnItemsRequest.ItemReturn(itemOf(po, p), bd(quantity))), "Bad"));
    }

    private void assertOwed(PurchaseOrderResponse po, String amount) {
        assertThat(po.outstandingBalance()).as("order").isEqualByComparingTo(amount);
        assertThat(ledger.getSupplierBalance(supplier.getId())).as("supplier account").isEqualByComparingTo(amount);
    }

    @Test
    void anOrderIsNotReceivedWhileAProductHasNotCome() {
        PurchaseOrderResponse po = order(PurchasePaymentMethod.CREDIT, line(honey, "4"), line(wax, "6"));

        assertThat(receive(po, honey, "4").status()).isEqualTo(PurchaseOrderStatus.PARTIALLY_RECEIVED);
        PurchaseOrderResponse done = receive(po, wax, "6");
        assertThat(done.status()).isEqualTo(PurchaseOrderStatus.RECEIVED);
        assertOwed(done, "1000.00");
    }

    @Test
    void aPrepaidOrderThatComesInPartCanBeClosedAndTheRestRefunded() {
        PurchaseOrderResponse po = order(PurchasePaymentMethod.CASH, line(honey, "10"));
        receive(po, honey, "4");

        PurchaseOrderResponse closed = purchaseOrders.closeShort(po.id(), "No more honey");
        assertThat(closed.status()).isEqualTo(PurchaseOrderStatus.RECEIVED);
        assertThat(closed.totalAmount()).isEqualByComparingTo("400.00");
        assertThat(ledger.getSupplierBalance(supplier.getId())).as("the supplier has 600 of ours").isEqualByComparingTo("-600.00");

        PurchaseOrderResponse refunded = purchaseOrders.recordRefund(po.id(),
                new RecordRefundRequest(bd("600.00"), PurchasePaymentMethod.CASH, null));
        assertThat(refunded.paidAmount()).isEqualByComparingTo("400.00");
        assertOwed(refunded, "0");
    }

    @Test
    void goodsSentBackDoNotLowerWhatCanStillCome() {
        PurchaseOrderResponse po = order(PurchasePaymentMethod.CREDIT, line(honey, "10"));
        receive(po, honey, "5");
        sendBack(po, honey, "2");

        assertThat(receive(po, honey, "3").status()).isEqualTo(PurchaseOrderStatus.PARTIALLY_RECEIVED);
        PurchaseOrderResponse done = receive(po, honey, "2");
        assertThat(done.status()).isEqualTo(PurchaseOrderStatus.RECEIVED);
        assertOwed(done, "800.00");
    }

    @Test
    void whenAllThatCameGoesBackTheOrderStaysOpenUntilItIsClosed() {
        PurchaseOrderResponse po = order(PurchasePaymentMethod.CREDIT, line(honey, "10"));
        receive(po, honey, "4");

        assertThat(sendBack(po, honey, "4").status()).isEqualTo(PurchaseOrderStatus.PARTIALLY_RECEIVED);
        PurchaseOrderResponse closed = purchaseOrders.closeShort(po.id(), "Bad honey");
        assertThat(closed.status()).isEqualTo(PurchaseOrderStatus.RETURNED);
        assertOwed(closed, "0");
    }

    @Test
    void aPaidOrderStaysWithItsSupplier() {
        Supplier other = supplier("Jaffna Bees " + suffix);
        PurchaseOrderResponse paid = order(PurchasePaymentMethod.CASH, line(honey, "10"));
        assertThatThrownBy(() -> purchaseOrders.updateOrder(paid.id(),
                new PurchaseOrderUpdateRequest(other.getId(), "x", List.of(line(honey, "10")))))
                .hasMessageContaining("already paid to Mannar Bees");

        PurchaseOrderResponse unpaid = order(PurchasePaymentMethod.CREDIT, line(honey, "10"));
        assertThat(purchaseOrders.updateOrder(unpaid.id(),
                new PurchaseOrderUpdateRequest(other.getId(), "x", List.of(line(honey, "10")))).supplierName())
                .startsWith("Jaffna Bees");
    }

    @Test
    void payingMoreThanTheOrderIsRefused() {
        assertThatThrownBy(() -> purchaseOrders.createOrder(new PurchaseOrderRequest(supplier.getId(), "test",
                List.of(line(honey, "10")), PurchasePaymentMethod.CREDIT, bd("1000.01"), null, PurchasePaymentMethod.CASH),
                admin.getId())).hasMessageContaining("more than the order total");
    }

    @Test
    void theSearchFindsSuppliersAndAnyPartOfTheNumber() {
        String number = order(PurchasePaymentMethod.CREDIT, line(honey, "1")).poNumber();
        assertThat(found("nnar bees " + suffix)).containsExactly(number);
        assertThat(found(number.substring(3).toLowerCase())).contains(number);
        assertThat(found("100%" + suffix)).isEmpty();
    }

    private List<String> found(String search) {
        return purchaseOrders.listOrders(search, PageRequest.of(0, 50)).map(PurchaseOrderResponse::poNumber).getContent();
    }

    @Test
    void aRunCannotMakeFarMoreThanItsRecipe() {
        PurchaseOrderResponse po = order(PurchasePaymentMethod.CREDIT, line(honey, "10"));
        receive(po, honey, "10");
        UUID recipe = recipes.create(new RecipeRequest(wax.getId(), bd("2"), bd("0"), null, true,
                List.of(new IngredientInput(honey.getId(), bd("1"), BigDecimal.ZERO)))).id();

        assertThatThrownBy(() -> production.create(new RunRequest(recipe, bd("1"), null, LocalDate.now(), bd("500"),
                null, null, null, null, null))).hasMessageContaining("recipe makes 2");
        assertThat(production.create(new RunRequest(recipe, bd("1"), null, LocalDate.now(), bd("3"),
                null, null, null, null, null)).summary().quantityMade()).isEqualByComparingTo("3");
    }
}
