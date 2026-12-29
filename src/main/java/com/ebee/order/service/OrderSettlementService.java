package com.ebee.order.service;

import com.ebee.accounting.entity.ProfitCorrection.Kind;
import com.ebee.accounting.service.LedgerService;
import com.ebee.common.security.SecurityService;
import com.ebee.combo.entity.ComboItem;
import com.ebee.customer.entity.Customer;
import com.ebee.customer.enums.AdvanceReferenceType;
import com.ebee.customer.service.CustomerService;
import com.ebee.inventory.service.InventoryService;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.enums.RefundChoice;
import com.ebee.tax.entity.VatEntry;
import com.ebee.tax.service.VatService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The one place that settles money and stock when an order's value goes down:
 * cancellation, item returns, approved return/exchange requests, and permanently
 * failed deliveries.
 *
 * <p>Ledger rules (see {@code LedgerTransactionType}):
 * <ol>
 *   <li>Post a CREDIT_NOTE for the value removed.</li>
 *   <li>If the customer has now paid more than the order is worth, give the excess back:
 *       REFUND (cash/bank) or ADVANCE_TRANSFER (into the advance wallet). Both are debits.</li>
 *   <li>Money the customer still owes stays owed — a return on a partly paid order first
 *       reduces what they owe; cash only goes back for real overpayment.</li>
 * </ol>
 * After settlement, {@code order.outstandingBalance} always equals {@code effectiveTotal - paidAmount},
 * which keeps the ledger balance equal to the sum of order outstandings.
 */
@Service
public class OrderSettlementService {

    private final InventoryService inventoryService;
    private final LedgerService ledgerService;
    private final CustomerService customerService;
    private final SecurityService securityService;
    private final VatService vatService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final com.ebee.order.repository.OrderItemLotRepository orderItemLotRepository;
    private final com.ebee.order.repository.OrderReturnRepository orderReturnRepository;
    private final BillDiscounts billDiscounts;
    private final com.ebee.accounting.service.ProfitCorrectionService profitCorrections;

    public OrderSettlementService(InventoryService inventoryService, LedgerService ledgerService,
                                  CustomerService customerService, SecurityService securityService,
                                  VatService vatService, com.ebee.finance.service.MoneyAccountService moneyAccountService,
                                  com.ebee.order.repository.OrderItemLotRepository orderItemLotRepository,
                                  com.ebee.order.repository.OrderReturnRepository orderReturnRepository,
                                  BillDiscounts billDiscounts,
                                  com.ebee.accounting.service.ProfitCorrectionService profitCorrections) {
        this.inventoryService = inventoryService;
        this.ledgerService = ledgerService;
        this.customerService = customerService;
        this.securityService = securityService;
        this.vatService = vatService;
        this.moneyAccountService = moneyAccountService;
        this.orderItemLotRepository = orderItemLotRepository;
        this.orderReturnRepository = orderReturnRepository;
        this.billDiscounts = billDiscounts;
        this.profitCorrections = profitCorrections;
    }

    /** A quantity of one order line being taken back. */
    public record ReturnLine(OrderItem item, BigDecimal quantity) {}

    /** What a settlement did, for events and responses. */
    public record Settlement(BigDecimal creditNote, BigDecimal refunded, BigDecimal toAdvance) {
        public boolean moneyReturned() {
            return refunded.signum() > 0 || toAdvance.signum() > 0;
        }
    }

    // ── Entry points ───────────────────────────────────────────────────

    /**
     * Cancel the whole order: optionally restore all remaining stock, credit-note the remaining
     * value, and give back everything paid. {@code order.totalAmount} is kept for history.
     */
    public Settlement cancel(Order order, RefundChoice refundChoice, boolean restoreStock, String reason) {
        // VAT on everything still kept is reversed (order.taxTotal is kept for history, like totalAmount).
        BigDecimal reversedTax = order.getItems().stream()
                .map(i -> i.getRetainedTax().setScale(2, java.math.RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        postCreditNoteVat(order, order.getTotalAmount(), reversedTax);
        if (restoreStock) {
            List<ReturnLine> lines = order.getItems().stream()
                    .filter(i -> i.getReturnableQuantity().signum() > 0)
                    .map(i -> new ReturnLine(i, i.getReturnableQuantity()))
                    .toList();
            restoreStock(order, lines, reason);
        }
        keepClosedMonths(order);
        BigDecimal remainingValue = order.getTotalAmount();
        return settleValueReduction(order, remainingValue, BigDecimal.ZERO, refundChoice, null, reason,
                AdvanceReferenceType.ORDER_CANCELLED);
    }

    /**
     * A cancelled order and its returns leave the reports. The months of the sale and of each return
     * keep what they showed when they are closed; the change then counts today.
     */
    private void keepClosedMonths(Order order) {
        BigDecimal sold = order.getTotalAmount().subtract(order.getTaxTotal());
        BigDecimal cost = order.getItems().stream()
                .filter(i -> i.getCostPrice() != null)
                .map(i -> i.getCostPrice().multiply(i.getQuantity().subtract(i.getReturnedQuantity())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        for (com.ebee.order.entity.OrderReturn back : orderReturnRepository.findByOrderId(order.getId())) {
            sold = sold.add(back.getNetAmount());
            cost = cost.add(back.getCostAmount());
            profitCorrections.orderDropped(Kind.REVENUE, order.getId(), back.getCreatedAt(), back.getNetAmount().negate());
            profitCorrections.orderDropped(Kind.COST, order.getId(), back.getCreatedAt(), back.getCostAmount().negate());
        }
        profitCorrections.orderDropped(Kind.REVENUE, order.getId(), order.getCreatedAt(), sold);
        profitCorrections.orderDropped(Kind.COST, order.getId(), order.getCreatedAt(), cost);
    }

    /**
     * Take back specific lines: mark them returned, restore stock (combos expand to their
     * products), lower {@code order.totalAmount}, and settle the money.
     */
    public Settlement returnLines(Order order, List<ReturnLine> lines, RefundChoice refundChoice, String reason) {
        return returnLines(order, lines, refundChoice, null, reason);
    }

    /** @param paidBy CASH or BANK_TRANSFER when the office chose how to hand the money back, else null */
    public Settlement returnLines(Order order, List<ReturnLine> lines, RefundChoice refundChoice, String paidBy, String reason) {
        BigDecimal returnedValue = BigDecimal.ZERO;
        // The same line can be listed more than once, so what counts is its total.
        java.util.Map<OrderItem, BigDecimal> asked = new java.util.IdentityHashMap<>();
        for (ReturnLine line : lines) {
            OrderItem item = line.item();
            BigDecimal total = asked.merge(item, line.quantity(), BigDecimal::add);
            if (line.quantity().stripTrailingZeros().scale() > 3) {
                throw new IllegalArgumentException("A quantity can have at most 3 decimals: " + line.quantity().toPlainString());
            }
            if (line.quantity().signum() <= 0 || total.compareTo(item.getReturnableQuantity()) > 0) {
                throw new IllegalArgumentException("Cannot return " + total + " of "
                        + lineName(item) + ". Returnable: " + item.getReturnableQuantity());
            }
            returnedValue = returnedValue.add(item.getUnitPrice().multiply(line.quantity()).setScale(2, java.math.RoundingMode.HALF_UP));
        }
        BigDecimal reversedTax = BigDecimal.ZERO;
        for (ReturnLine line : lines) {
            reversedTax = reversedTax.add(line.item().getUnitTax().multiply(line.quantity()).setScale(2, java.math.RoundingMode.HALF_UP));
        }
        List<BigDecimal> costs = restoreStock(order, lines, reason);
        for (int i = 0; i < lines.size(); i++) {
            takeOffLine(lines.get(i), costs.get(i));
        }
        // Part returns are each rounded to the cent; the last one takes whatever cents are left.
        if (order.getItems().stream().allMatch(OrderItem::isFullyReturned)) {
            returnedValue = lastCents(returnedValue, order.getTotalAmount());
            reversedTax = lastCents(reversedTax, order.getTaxTotal());
        }
        order.setTaxTotal(order.getTaxTotal().subtract(reversedTax).max(BigDecimal.ZERO));
        postCreditNoteVat(order, returnedValue, reversedTax);

        BigDecimal newTotal = order.getTotalAmount().subtract(returnedValue).max(BigDecimal.ZERO);
        order.setTotalAmount(newTotal);
        recordReturnForReports(order, costs, returnedValue.subtract(reversedTax));
        return settleValueReduction(order, returnedValue, newTotal, refundChoice, paidBy, reason,
                AdvanceReferenceType.ORDER_RETURNED);
    }

    /**
     * Marks the quantity returned. A line sold from batches of different cost keeps the cost of the units
     * the customer still has, so the profit and the stock agree on what came back.
     */
    private static void takeOffLine(ReturnLine line, BigDecimal costBack) {
        OrderItem item = line.item();
        BigDecimal kept = item.getQuantity().subtract(item.getReturnedQuantity());
        BigDecimal left = kept.subtract(line.quantity());
        if (item.getCostPrice() != null && left.signum() > 0) {
            BigDecimal costLeft = item.getCostPrice().multiply(kept).subtract(costBack).max(BigDecimal.ZERO);
            item.setCostPrice(costLeft.divide(left, 4, java.math.RoundingMode.HALF_UP));
        }
        item.setReturnedQuantity(item.getReturnedQuantity().add(line.quantity()));
    }

    private static final BigDecimal A_FEW_CENTS = new BigDecimal("0.05");

    private static BigDecimal lastCents(BigDecimal amount, BigDecimal remaining) {
        return remaining.subtract(amount).abs().compareTo(A_FEW_CENTS) <= 0 ? remaining : amount;
    }

    /**
     * Dates the return (value without VAT, and cost of the goods) so reports show it in the month it
     * happened rather than lowering the month the order was sold in.
     */
    private void recordReturnForReports(Order order, List<BigDecimal> costs, BigDecimal netValue) {
        BigDecimal cost = costs.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        orderReturnRepository.save(new com.ebee.order.entity.OrderReturn(order.getId(),
                netValue.max(BigDecimal.ZERO), cost.setScale(2, java.math.RoundingMode.HALF_UP)));
    }

    /** Whether cancelling would give money back (so a refund choice is required). A discount is not money. */
    public static boolean cancelReturnsMoney(Order order) {
        return order.getPaidAmount().compareTo(order.getBillDiscount()) > 0;
    }

    // ── Core ───────────────────────────────────────────────────────────

    private Settlement settleValueReduction(Order order, BigDecimal valueRemoved, BigDecimal effectiveTotal,
                                            RefundChoice refundChoice, String paidBy, String reason,
                                            AdvanceReferenceType advanceRefType) {
        Customer customer = order.getCustomer();
        if (customer == null) {
            throw new IllegalArgumentException("Order has no customer assigned");
        }
        UUID actor = securityService.getCurrentUserId();
        String label = reason + " - Order #" + order.getOrderNumber();

        if (valueRemoved.signum() > 0) {
            ledgerService.recordCustomerCreditNote(customer.getId(), order.getId(), valueRemoved, label, actor);
        }

        // The discount on the goods goes back with them: only money the customer really paid is returned.
        BigDecimal discountBack = BillDiscounts.shareOf(order, valueRemoved, effectiveTotal.add(valueRemoved));
        if (discountBack.signum() > 0) {
            billDiscounts.takeBack(order, discountBack, reason, actor);
        }

        BigDecimal paid = order.getPaidAmount();
        BigDecimal overpaid = paid.subtract(effectiveTotal).max(BigDecimal.ZERO);
        BigDecimal refunded = BigDecimal.ZERO;
        BigDecimal toAdvance = BigDecimal.ZERO;

        if (overpaid.signum() > 0) {
            if (refundChoice == null) {
                throw new IllegalArgumentException(
                        "refundChoice (REFUND or CREDIT_ADVANCE) is required: customer has paid "
                                + paid + " against a value of " + effectiveTotal);
            }
            if (refundChoice == RefundChoice.CREDIT_ADVANCE) {
                customerService.creditToAdvance(customer, overpaid, advanceRefType,
                        order.getId(), "Credited from " + label);
                ledgerService.recordCustomerAdvanceTransfer(customer.getId(), order.getId(), overpaid,
                        "Moved to advance: " + label, actor);
                toAdvance = overpaid;
            } else {
                ledgerService.recordCustomerRefund(customer.getId(), order.getId(), overpaid,
                        "Refund: " + label, actor);
                // Cash/bank goes back out of the account(s) the customer's money came into.
                moneyAccountService.recordCustomerRefund(order.getId(), overpaid,
                        order.getPaymentMethod() != null ? order.getPaymentMethod().name() : null, paidBy, "Refund: " + label);
                refunded = overpaid;
            }
            paid = paid.subtract(overpaid);
            order.setPaidAmount(paid);
        }

        order.setOutstandingBalance(effectiveTotal.subtract(paid).max(BigDecimal.ZERO));
        order.setPaymentStatus(paymentStatusAfter(order, paid, overpaid));

        customerService.syncAllBalances(customer);
        return new Settlement(valueRemoved, refunded, toAdvance);
    }

    private static PaymentStatus paymentStatusAfter(Order order, BigDecimal paid, BigDecimal returned) {
        if (paid.signum() == 0) {
            return returned.signum() > 0 ? PaymentStatus.REFUNDED : PaymentStatus.UNPAID;
        }
        return order.getOutstandingBalance().signum() == 0 ? PaymentStatus.PAID : PaymentStatus.PARTIALLY_PAID;
    }

    /** Negative OUTPUT VAT entry for value removed from a sale, dated today. */
    private void postCreditNoteVat(Order order, BigDecimal grossRemoved, BigDecimal taxRemoved) {
        vatService.post(VatEntry.Direction.OUTPUT, VatEntry.SourceType.CREDIT_NOTE, order.getId(),
                order.getOrderNumber(), grossRemoved.subtract(taxRemoved).negate(), taxRemoved.negate());
    }

    // ── Stock ──────────────────────────────────────────────────────────

    /**
     * Restore stock for the given lines. Combo lines expand to their component products.
     *
     * @return what the goods of each line cost, as they went back into stock
     */
    public List<BigDecimal> restoreStock(Order order, List<ReturnLine> lines, String reason) {
        StockRows rows = new StockRows();
        List<BigDecimal> lineCosts = new ArrayList<>();
        String note = reason + " - Order " + order.getOrderNumber();

        for (ReturnLine line : lines) {
            OrderItem item = line.item();
            int firstRow = rows.unitCosts.size();
            List<com.ebee.order.entity.OrderItemLot> soldLots = item.getId() != null
                    ? orderItemLotRepository.findByOrderItemIdOrderByCreatedAtAsc(item.getId()) : List.of();
            if (item.getCombo() != null) {
                for (ComboItem ci : item.getCombo().getItems()) {
                    // Per-component cost is only known when the sold lots were recorded.
                    returnUnits(rows, soldLots, ci.getProduct().getId(), ci.getQuantity().multiply(line.quantity()), null,
                            note + " (combo " + item.getCombo().getName() + ")");
                }
            } else if (item.getProduct() != null) {
                // Lines sold by the pack: quantity is in packs, stock moves in stock units.
                BigDecimal stockUnits = item.toStockUnits(line.quantity());
                BigDecimal unitCost = item.getCostPrice() == null ? null
                        : item.getCostPrice().divide(BigDecimal.valueOf(item.getUnitsPerSalesUnit()), 4, java.math.RoundingMode.HALF_UP);
                returnUnits(rows, soldLots, item.getProduct().getId(), stockUnits, unitCost, note);
            }
            lineCosts.add(rows.costFrom(firstRow, item.getCostPrice() == null ? BigDecimal.ZERO
                    : item.getCostPrice().multiply(line.quantity())));
        }
        if (!rows.productIds.isEmpty()) {
            // Back to where it was shipped from (pre-V127 orders were backfilled to the default location).
            UUID locationId = order.getLocation() != null ? order.getLocation().getId() : null;
            inventoryService.returnStock(locationId, rows.productIds, rows.quantities, rows.unitCosts, rows.lots, rows.notes);
        }
        return lineCosts;
    }

    /** Stock rows to put back, one per (product, lot). */
    private static final class StockRows {
        final List<UUID> productIds = new ArrayList<>();
        final List<BigDecimal> quantities = new ArrayList<>();
        final List<BigDecimal> unitCosts = new ArrayList<>();
        final List<com.ebee.inventory.dto.LotInfo> lots = new ArrayList<>();
        final List<String> notes = new ArrayList<>();

        void add(UUID productId, BigDecimal qty, BigDecimal unitCost, com.ebee.inventory.dto.LotInfo lot, String note) {
            productIds.add(productId);
            quantities.add(qty);
            unitCosts.add(unitCost);
            lots.add(lot);
            notes.add(note);
        }

        /** Cost of the rows added since {@code first}, or {@code otherwise} when one has no known cost. */
        BigDecimal costFrom(int first, BigDecimal otherwise) {
            BigDecimal cost = BigDecimal.ZERO;
            for (int i = first; i < unitCosts.size(); i++) {
                if (unitCosts.get(i) == null) {
                    return otherwise;
                }
                cost = cost.add(unitCosts.get(i).multiply(quantities.get(i)));
            }
            return first == unitCosts.size() ? otherwise : cost;
        }
    }

    /**
     * Put {@code qty} units of a product back. Units go back into the lots they were sold from
     * (latest taken first) at their exact cost, lot number and expiry; any units without a
     * recorded lot (orders before V128) go back at {@code fallbackUnitCost}.
     */
    private void returnUnits(StockRows rows, List<com.ebee.order.entity.OrderItemLot> soldLots, UUID productId, BigDecimal qty,
                             BigDecimal fallbackUnitCost, String note) {
        BigDecimal remaining = qty;
        for (int i = soldLots.size() - 1; i >= 0 && remaining.signum() > 0; i--) {
            com.ebee.order.entity.OrderItemLot lot = soldLots.get(i);
            if (!lot.getProductId().equals(productId) || lot.getReturnable().signum() <= 0) {
                continue;
            }
            BigDecimal back = remaining.min(lot.getReturnable());
            lot.setReturnedQuantity(lot.getReturnedQuantity().add(back));
            rows.add(productId, back, lot.getUnitCost(),
                    new com.ebee.inventory.dto.LotInfo(lot.getLotNumber(), lot.getExpiryDate(), null),
                    note + (lot.getLotNumber() != null ? " (lot " + lot.getLotNumber() + ")" : ""));
            remaining = remaining.subtract(back);
        }
        if (remaining.signum() > 0) {
            rows.add(productId, remaining, fallbackUnitCost, null, note);
        }
    }

    static String lineName(OrderItem item) {
        if (item.getCombo() != null) {
            return "combo " + item.getCombo().getName();
        }
        return item.getProduct() != null ? item.getProduct().getName() : "item " + item.getId();
    }
}
