package com.ebee.order.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Address;
import com.ebee.customer.entity.Customer;
import com.ebee.expense.dto.ExpenseResponse;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.repository.ExpenseRepository;
import com.ebee.expense.service.ExpenseService;
import com.ebee.finance.entity.AccountTransaction;
import com.ebee.finance.repository.AccountTransactionRepository;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.dto.GiveDiscountRequest;
import com.ebee.order.dto.OrderItemRequest;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.ReturnItemRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.order.repository.PaymentRepository;
import com.ebee.product.entity.Product;
import com.ebee.support.RealDatabaseTest;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A bill discount is an expense, never money: it is not refunded, and it leaves expenses with the goods. */
@Transactional
class BillDiscountIntegrationTest extends RealDatabaseTest {

    @Autowired private OrderService orders;
    @Autowired private OrderDiscountService discounts;
    @Autowired private OrderPdfService pdfs;
    @Autowired private ReturnExchangeService exchanges;
    @Autowired private InventoryService inventory;
    @Autowired private LedgerService ledger;
    @Autowired private PaymentRepository payments;
    @Autowired private ExpenseRepository expenses;
    @Autowired private ExpenseService expenseService;
    @Autowired private AccountTransactionRepository accountTransactions;
    @Autowired private com.ebee.report.service.ReportsService reports;
    @Autowired private EntityManager em;

    private Agent agent;
    private Customer customer;
    private Product board;

    @BeforeEach
    void setUpData() {
        ensureDefaultCommissionRate();
        agent = agent();
        customer = customer();
        customer.setAddress(Address.builder().customer(customer).district(District.MN)
                .city("Mannar").street("Main Street").country("Sri Lanka").build());
        customer = customerRepository.save(customer);
        board = product("3600.00");
        inventory.recordPurchaseStocks(null, List.of(board.getId()), List.of(BigDecimal.TEN),
                List.of(new BigDecimal("2000.00")), List.of("Opening"));
    }

    /** Four at 3,600 = 14,400, with {@code cash} paid. */
    private UUID order(String cash) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(board.getItemCode());
        item.setQuantity(BigDecimal.valueOf(4));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(PaymentMethod.CASH);
        request.setPaidAmount(new BigDecimal(cash));
        request.setItems(List.of(item));
        return orders.createOrder(request).getId();
    }

    private void delivered(UUID id) {
        Order order = orderRepository.findById(id).orElseThrow();
        order.setStatus(OrderStatus.DELIVERED);
        orderRepository.saveAndFlush(order);
    }

    private OrderResponse give(UUID id, String amount, String reason) {
        return discounts.giveDiscount(id, new GiveDiscountRequest(new BigDecimal(amount), reason));
    }

    private OrderResponse giveBack(UUID id, int quantity, RefundChoice choice) {
        UUID line = orderRepository.findById(id).orElseThrow().getItems().get(0).getId();
        return orders.returnOrder(id, new ReturnOrderItemRequest(
                List.of(new ReturnItemRequest(line, BigDecimal.valueOf(quantity))), choice, null));
    }

    private void assertMoney(OrderResponse order, String paid, String discount, String owed) {
        assertThat(order.getPaidAmount().subtract(order.getBillDiscount())).as("paid").isEqualByComparingTo(paid);
        assertThat(order.getBillDiscount()).as("discount").isEqualByComparingTo(discount);
        assertThat(order.getOutstandingBalance()).as("owed").isEqualByComparingTo(owed);
        assertThat(ledger.getCustomerBalance(customer.getId())).as("customer account").isEqualByComparingTo(owed);
        assertThat(discountExpense()).as("discount in expenses").isEqualByComparingTo(discount);
        assertThat(payments.findByOrderIdOrderByCreatedAtAsc(order.getId()).stream()
                .filter(p -> p.getPaymentMethod() == PaymentMethod.DISCOUNT)
                .map(p -> p.getAmount()).reduce(BigDecimal.ZERO, BigDecimal::add)).as("discount payments").isEqualByComparingTo(discount);
    }

    private BigDecimal discountExpense() {
        return expenseService.searchExpenses(null, ExpenseCategory.DISCOUNT, "Customer " + suffix, false, false, 0, 50)
                .getContent().stream().map(ExpenseResponse::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal refunded(UUID id) {
        return accountTransactions.findByReferenceTypeAndReferenceIdAndDirection("ORDER", id, AccountTransaction.Direction.OUT)
                .stream().map(AccountTransaction::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private OrderRequest newOrder(PaymentMethod method, String cash, String discount, String reason) {
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(board.getItemCode());
        item.setQuantity(BigDecimal.valueOf(4));
        OrderRequest request = new OrderRequest();
        request.setAgentCode(agent.getAgentCode());
        request.setCustomerPhoneNumber(customer.getPhoneNumber());
        request.setPaymentMethod(method);
        request.setPaidAmount(cash == null ? null : new BigDecimal(cash));
        request.setItems(List.of(item));
        request.setBillDiscount(new BigDecimal(discount));
        request.setBillDiscountReason(reason);
        return request;
    }

    @Test
    void aDiscountGivenWithTheOrderIsBookedLikeOneGivenLater() {
        OrderResponse paid = orders.createOrder(newOrder(PaymentMethod.CASH, "13400", "1000", "Regular customer"));
        assertMoney(paid, "13400", "1000", "0");
        assertThat(paid.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(paid.getTotalAmount()).isEqualByComparingTo("14400");
    }

    @Test
    void onDeliveryTheDriverCollectsTheRest() {
        OrderResponse cod = orders.createOrder(newOrder(PaymentMethod.COD, null, "1000", "Regular customer"));
        assertMoney(cod, "0", "1000", "13400");
    }

    @Test
    void aDiscountWithTheOrderIsRefusedWhenItIsTooMuchOrUnexplained() {
        assertThatThrownBy(() -> orders.createOrder(newOrder(PaymentMethod.CASH, "14000", "1000", "Regular customer")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("balance of 400");
        assertThatThrownBy(() -> orders.createOrder(newOrder(PaymentMethod.COD, null, "1000", " ")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("reason is required");
    }

    @Test
    void anAgentCannotGiveABillDiscountWithAnOrder() {
        OrderRequest request = newOrder(PaymentMethod.COD, null, "1000", "Regular customer");
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(agent.getUser().getEmail(), null,
                        List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_AGENT"))));
        assertThatThrownBy(() -> orders.createOrder(request))
                .isInstanceOf(org.springframework.security.access.AccessDeniedException.class);
        assertThat(orderRepository.findByCustomerIdWithDetails(customer.getId())).isEmpty();
    }

    @Test
    void thePreviewTellsTheProductsOwnDiscountFromTheExtraOne() {
        board.setDiscountType("PERCENTAGE");
        board.setDiscountValue(BigDecimal.TEN);
        board.setMaxDiscountType("PERCENTAGE");
        board.setMaxDiscountValue(BigDecimal.TEN);
        board = productRepository.saveAndFlush(board);
        OrderItemRequest item = new OrderItemRequest();
        item.setProductItemCode(board.getItemCode());
        item.setQuantity(BigDecimal.ONE);
        item.setDiscountType(com.ebee.common.enums.DiscountType.PERCENTAGE);
        item.setDiscountValue(new BigDecimal("5"));
        com.ebee.order.dto.OrderPreviewRequest request = new com.ebee.order.dto.OrderPreviewRequest();
        request.setItems(List.of(item));

        var line = orders.previewOrder(request).lines().get(0);

        assertThat(line.listUnitPrice()).isEqualByComparingTo("3600");
        assertThat(line.productUnitPrice()).isEqualByComparingTo("3240");
        assertThat(line.unitPrice()).isEqualByComparingTo("3078");
    }

    @Test
    void returningPartTakesTheSameShareOfTheDiscount() {
        UUID id = order("11400");
        assertMoney(give(id, "3000", "Regular customer"), "11400", "3000", "0");
        delivered(id);

        assertMoney(giveBack(id, 1, RefundChoice.REFUND), "8550", "2250", "0");
        assertThat(refunded(id)).isEqualByComparingTo("2850");

        assertThat(giveBack(id, 3, RefundChoice.REFUND).getPaymentStatus()).isEqualTo(PaymentStatus.REFUNDED);
        assertThat(refunded(id)).isEqualByComparingTo("11400");
        assertThat(discountExpense()).isEqualByComparingTo("0");
        assertThat(ledger.getCustomerBalance(customer.getId())).isEqualByComparingTo("0");
    }

    @Test
    void cancellingGivesBackOnlyTheMoneyPaid() {
        UUID id = order("11400");
        give(id, "3000", "Regular customer");

        OrderResponse cancelled = orders.cancelOrder(id, new OrderSettlementRequest(RefundChoice.CREDIT_ADVANCE, "Changed mind"));

        assertMoney(cancelled, "0", "0", "0");
        assertThat(customerRepository.findById(customer.getId()).orElseThrow().getAdvanceBalance()).isEqualByComparingTo("11400");
    }

    @Test
    void anOrderWithOnlyADiscountCancelsWithoutARefundChoice() {
        UUID id = order("0");
        give(id, "3000", "Regular customer");

        assertMoney(orders.cancelOrder(id, new OrderSettlementRequest(null, "Changed mind")), "0", "0", "0");
        assertThat(refunded(id)).isEqualByComparingTo("0");
    }

    @Test
    void aReturnOnAPartPaidOrderFirstLowersWhatIsOwed() {
        UUID id = order("5000");
        give(id, "3000", "Regular customer");
        delivered(id);

        // 10,800 of goods less 2,250 discount less 5,000 paid
        assertMoney(giveBack(id, 1, null), "5000", "2250", "3550");
    }

    @Test
    void undoingADiscountMakesTheCustomerOweItAgain() {
        UUID id = order("11400");
        give(id, "1000", "Regular customer");
        give(id, "2000", "Dented box");
        List<ExpenseResponse> active = discounts.activeDiscounts(id);
        assertThat(active).extracting(ExpenseResponse::getDiscountNote).containsExactly("Regular customer", "Dented box");

        OrderResponse undone = discounts.undoDiscount(id, active.get(1).getId(), "Wrong order");

        assertMoney(undone, "11400", "1000", "2000");
        assertThat(undone.getPaymentStatus()).isEqualTo(PaymentStatus.PARTIALLY_PAID);
        assertThat(discounts.activeDiscounts(id)).extracting(ExpenseResponse::getDiscountNote).containsExactly("Regular customer");
        assertThatThrownBy(() -> discounts.undoDiscount(id, active.get(1).getId(), "Again"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("already");

        // It can be paid after all, or discounted again.
        orders.recordPayment(id, new RecordPaymentRequest(new BigDecimal("500"), PaymentMethod.CASH, null, null));
        assertMoney(give(id, "1500", "Agreed"), "11900", "2500", "0");
    }

    @Test
    void aReturnIsSharedOverSeveralDiscounts() {
        UUID id = order("11400");
        give(id, "1000", "First");
        give(id, "2000", "Second");
        delivered(id);
        giveBack(id, 1, RefundChoice.REFUND);

        assertThat(discounts.activeDiscounts(id)).extracting(d -> d.getDiscountLeft().stripTrailingZeros().toPlainString())
                .containsExactly("750", "1500");
    }

    @Test
    void theExpenseCarriesItsOrder() {
        UUID id = order("11400");
        OrderResponse order = give(id, "3000", "Regular customer");

        ExpenseResponse found = expenseService.searchExpenses(null, null, order.getOrderNumber(), false, false, 0, 10)
                .getContent().get(0);
        assertThat(found.getOrderId()).isEqualTo(id);
        assertThat(found.getCustomerName()).isEqualTo("Test Customer " + suffix);
        assertThat(found.getDiscountNote()).isEqualTo("Regular customer");
        assertThat(found.getOrderTotal()).isEqualByComparingTo("14400");
        assertThat(found.getOrderPaid()).isEqualByComparingTo("11400");
        assertThat(found.getOrderDiscount()).isEqualByComparingTo("3000");
        assertThat(found.getDiscountLeft()).isEqualByComparingTo("3000");
        assertThat(expenseService.getExpenseById(found.getId()).getDiscountLeft()).isEqualByComparingTo("3000");
    }

    @Test
    void anApprovedReturnRequestReadsTheOrderAfterLockingIt() {
        UUID id = order("11400");
        give(id, "3000", "Regular customer");
        delivered(id);
        UUID line = orderRepository.findById(id).orElseThrow().getItems().get(0).getId();
        UUID request = exchanges.initiateReturnExchange(id, new com.ebee.order.dto.InitiateReturnExchangeRequest(
                List.of(new ReturnItemRequest(line, BigDecimal.ONE)), "Damaged")).id();
        em.flush();
        em.clear();
        var statistics = em.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class);
        var pending = em.find(com.ebee.order.entity.ReturnExchangeRequest.class, request);
        // Still a proxy, so the order is read only after the lock is held
        pending.getOrder().getId();
        assertThat(statistics.getPersistenceUnitUtil().isLoaded(pending.getOrder())).isFalse();

        exchanges.reviewReturnExchange(request, new com.ebee.order.dto.ReviewReturnExchangeRequest(
                new BigDecimal("3600.00"), com.ebee.order.enums.ReturnExchangeResolution.CASH, null), agent.getUser().getId());

        Order after = orderRepository.findById(id).orElseThrow();
        assertThat(after.getBillDiscount()).isEqualByComparingTo("2250");
        assertThat(after.getPaidAmount()).isEqualByComparingTo("10800");
        assertThat(after.getOutstandingBalance()).isEqualByComparingTo("0");
    }

    @Test
    void profitCountsADiscountOnce() {
        LocalDate today = LocalDate.now();
        UUID id = order("11400");
        em.flush();
        BigDecimal before = reports.getSummary(today, today).getFinance().getNetProfit();
        give(id, "3000", "Regular customer");
        em.flush();

        // The sale counts in full and the discount is an expense, so it comes off exactly once
        assertThat(reports.getSummary(today, today).getFinance().getNetProfit())
                .isEqualByComparingTo(before.subtract(new BigDecimal("3000")));
    }

    @Test
    void aDiscountIsNotCollectedMoney() {
        LocalDateTime start = LocalDate.now().atStartOfDay();
        BigDecimal before = orderRepository.sumCollectedRevenueByDateRange(start, start.plusDays(1));
        UUID id = order("11400");
        give(id, "3000", "Regular customer");
        em.flush();

        assertThat(orderRepository.sumCollectedRevenueByDateRange(start, start.plusDays(1)).subtract(before))
                .isEqualByComparingTo("11400");
    }

    @Test
    void printedBillsShowTheDiscount() throws Exception {
        UUID id = order("11000");
        give(id, "3000", "Regular customer");
        for (byte[] pdf : List.of(pdfs.generateInvoicePdf(id), pdfs.generateReceiptPdf(id))) {
            var reader = new org.openpdf.text.pdf.PdfReader(pdf);
            assertThat(new org.openpdf.text.pdf.parser.PdfTextExtractor(reader).getTextFromPage(1))
                    .contains("Bill discount", "-3000.00", "Paid", "-11000.00", "Balance", "400.00");
        }
    }
}
