package com.ebee.order.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.commission.entity.Commission;
import com.ebee.common.util.NumberUtils;
import com.ebee.notification.DriverNotifier;
import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.util.OrderItemSummaryBuilder;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderNotificationService {

    private static final Set<String> HTML_KEYS = Set.of(
            "itemSummaryHtml", "savingsBlock", "commissionBlock", "savingsContext"
    );

    private final NotificationPort notificationPort;
    private final DriverNotifier pushNotifier;

    public void sendOrderCreated(Order order, Commission commission) {
        BigDecimal totalSavings = OrderItemSummaryBuilder.totalSavings(order);
        boolean hasSavings = totalSavings.compareTo(BigDecimal.ZERO) > 0;
        BigDecimal originalAmount = OrderItemSummaryBuilder.totalOriginalAmount(order);
        BigDecimal totalAmount = order.getTotalAmount() != null ? order.getTotalAmount() : BigDecimal.ZERO;

        String itemSummaryHtml = OrderItemSummaryBuilder.buildItemSummaryHtml(order);
        String itemSummaryBullet = OrderItemSummaryBuilder.buildItemSummaryBullet(order);

        String savingsBlockHtml = hasSavings
                ? "<div class=\"discount-breakdown\"><p><strong>You saved LKR "
                + NumberUtils.formatAmount(totalSavings) + " on this order.</strong></p></div>"
                : "";
        String savingsBlockTxt = hasSavings
                ? "You saved LKR " + NumberUtils.formatAmount(totalSavings) + " on this order."
                : "";

        // A bill discount lowers what is paid, not the order total, so it is said on its own.
        BigDecimal billDiscount = order.getBillDiscount();
        String billDiscountTxt = billDiscount != null && billDiscount.signum() > 0
                ? " Bill discount LKR " + NumberUtils.formatAmount(billDiscount) + ", so LKR "
                + NumberUtils.formatAmount(totalAmount.subtract(billDiscount)) + " to pay."
                : "";
        if (!billDiscountTxt.isEmpty()) {
            savingsBlockHtml += "<div class=\"discount-breakdown\"><p><strong>" + billDiscountTxt.trim() + "</strong></p></div>";
        }

        if (order.getCustomer() != null) {
            Map<String, String> p = new HashMap<>();
            p.put("firstName", OrderItemSummaryBuilder.customerDisplayName(order.getCustomer()));
            p.put("orderNumber", order.getOrderNumber());
            p.put("billDiscountTxt", billDiscountTxt);
            p.put("itemSummaryHtml", itemSummaryHtml);
            p.put("itemSummary", itemSummaryBullet);
            p.put("subtotal", NumberUtils.formatAmount(originalAmount));
            p.put("discount", NumberUtils.formatAmount(totalSavings));
            p.put("totalAmount", NumberUtils.formatAmount(totalAmount));
            p.put("savingsBlock", savingsBlockHtml);
            p.put("savingsBlockTxt", savingsBlockTxt);
            notificationPort.notifyCustomer(order.getCustomer(),
                    "Order placed: " + order.getOrderNumber(),
                    "order-created-customer", p, HTML_KEYS);
        }

        if (order.getAgent() != null) {
            String agentName = order.getAgent().getUser().getFirstName();
            String customerName = order.getCustomer() != null
                    ? OrderItemSummaryBuilder.customerDisplayName(order.getCustomer())
                    : "Walk-in";

            String commissionBlockHtml = commission != null
                    ? "<div class=\"commission-box\"><p><strong>Your commission:</strong> LKR "
                    + NumberUtils.formatAmount(commission.getCommissionAmount()) + "</p></div>"
                    : "";
            String commissionBlockTxt = commission != null
                    ? "Commission: LKR " + NumberUtils.formatAmount(commission.getCommissionAmount())
                    + " (" + commission.getCommissionRate().toPlainString() + "% rate)."
                    : "";

            Map<String, String> p = new HashMap<>();
            p.put("agentName", agentName);
            p.put("customerName", customerName);
            p.put("orderNumber", order.getOrderNumber());
            p.put("itemSummaryHtml", itemSummaryHtml);
            p.put("itemSummary", itemSummaryBullet);
            p.put("subtotal", NumberUtils.formatAmount(originalAmount));
            p.put("discount", NumberUtils.formatAmount(totalSavings));
            p.put("totalAmount", NumberUtils.formatAmount(totalAmount));
            p.put("savingsBlock", savingsBlockHtml);
            p.put("savingsBlockTxt", savingsBlockTxt);
            p.put("commissionBlock", commissionBlockHtml);
            p.put("commissionBlockTxt", commissionBlockTxt);
            notificationPort.notifyAgent(order.getAgent(),
                    "New order: " + order.getOrderNumber(),
                    "order-created-agent", p, HTML_KEYS);

            String alertMsg = order.getOrderNumber() + ", LKR " + NumberUtils.formatAmount(totalAmount);
            alertAgent(order, AlertType.ORDER_CREATED,
                    "New order", alertMsg,
                    order.getId(), "order");

            if (commission != null) {
                String savingsContextHtml = hasSavings
                        ? "<p><strong>Subtotal (before discount):</strong> LKR "
                        + NumberUtils.formatAmount(originalAmount) + "</p>\n"
                        + "<p class=\"savings\"><strong>Customer Savings:</strong> LKR "
                        + NumberUtils.formatAmount(totalSavings) + "</p>"
                        : "";
                String savingsContextTxt = hasSavings
                        ? "Subtotal: LKR " + NumberUtils.formatAmount(originalAmount)
                        + ", Customer Savings: LKR " + NumberUtils.formatAmount(totalSavings) + "."
                        : "";

                Map<String, String> cp = new HashMap<>();
                cp.put("agentName", agentName);
                cp.put("orderNumber", order.getOrderNumber());
                cp.put("totalAmount", NumberUtils.formatAmount(totalAmount));
                cp.put("commissionAmount", NumberUtils.formatAmount(commission.getCommissionAmount()));
                cp.put("commissionRate", commission.getCommissionRate().toPlainString());
                cp.put("savingsContext", savingsContextHtml);
                cp.put("savingsContextTxt", savingsContextTxt);
                cp.put("originalAmount", NumberUtils.formatAmount(originalAmount));
                cp.put("totalSavings", NumberUtils.formatAmount(totalSavings));
                notificationPort.notifyAgent(order.getAgent(),
                        "Commission: " + order.getOrderNumber(),
                        "order-commission-calculated", cp, HTML_KEYS);

                String commissionAlert = "Commission LKR " + NumberUtils.formatAmount(commission.getCommissionAmount())
                        + " at " + commission.getCommissionRate().toPlainString()
                        + "% for order " + order.getOrderNumber() + ".";
                alertAgent(order, AlertType.COMMISSION_CALCULATED,
                        "Commission: " + order.getOrderNumber(), commissionAlert,
                        commission.getId(), "commission");
            }
        }
    }

    public void sendOrderStatus(Order order) {
        boolean isMajor = order.getStatus() == OrderStatus.DELIVERED;

        if (order.getCustomer() != null && isMajor) {
            String statusLabel = "Delivered";

            Map<String, String> p = new HashMap<>();
            p.put("firstName", OrderItemSummaryBuilder.customerDisplayName(order.getCustomer()));
            p.put("orderNumber", order.getOrderNumber());
            p.put("statusLabel", statusLabel);
            notificationPort.notifyCustomer(order.getCustomer(),
                    "Order " + statusLabel + " – " + order.getOrderNumber(),
                    "order-status-customer", p, Set.of());
        }

        if (order.getAgent() != null) {
            String statusLabel = switch (order.getStatus()) {
                case CONFIRMED -> "Confirmed";
                case PROCESSING -> "Processing";
                case SHIPPED -> "Shipped";
                case DELIVERED -> "Delivered";
                case RETURNED -> "Returned";
                default -> null;
            };

            if (statusLabel != null) {
                String customerName = order.getCustomer() != null
                        ? OrderItemSummaryBuilder.customerDisplayName(order.getCustomer())
                        : "Walk-in";

                if (isMajor) {
                    Map<String, String> p = new HashMap<>();
                    p.put("agentName", order.getAgent().getUser().getFirstName());
                    p.put("customerName", customerName);
                    p.put("orderNumber", order.getOrderNumber());
                    p.put("statusLabel", statusLabel);
                    notificationPort.notifyAgent(order.getAgent(),
                            "Order " + statusLabel + " – " + order.getOrderNumber(),
                            "order-status-agent", p, Set.of());
                }

                String alertMsg = order.getOrderNumber() + ", " + customerName;
                alertAgent(order, AlertType.ORDER_STATUS_CHANGED,
                        "Order " + statusLabel.toLowerCase(java.util.Locale.ROOT), alertMsg,
                        order.getId(), "order");
            }
        }
    }

    public void sendOrderCancelled(Order order) {
        if (order.getCustomer() != null) {
            Map<String, String> p = new HashMap<>();
            p.put("firstName", OrderItemSummaryBuilder.customerDisplayName(order.getCustomer()));
            p.put("orderNumber", order.getOrderNumber());
            notificationPort.notifyCustomer(order.getCustomer(),
                    "Order cancelled: " + order.getOrderNumber(),
                    "order-cancelled-customer", p, Set.of());
        }

        if (order.getAgent() != null) {
            String customerName = order.getCustomer() != null
                    ? OrderItemSummaryBuilder.customerDisplayName(order.getCustomer())
                    : "Walk-in";
            Map<String, String> p = new HashMap<>();
            p.put("agentName", order.getAgent().getUser().getFirstName());
            p.put("customerName", customerName);
            p.put("orderNumber", order.getOrderNumber());
            notificationPort.notifyAgent(order.getAgent(),
                    "Order cancelled: " + order.getOrderNumber(),
                    "order-cancelled-agent", p, Set.of());

            String alertMsg = order.getOrderNumber() + ", " + customerName;
            alertAgent(order, AlertType.ORDER_CANCELLED,
                    "Order cancelled", alertMsg,
                    order.getId(), "order");
        }
    }

    /** An alert in the app and, when the agent has signed in on a phone, a push to it. */
    private void alertAgent(Order order, AlertType type, String title, String message,
                            UUID referenceId, String referenceType) {
        var agent = order.getAgent();
        // No push to say "new order" to the agent who has just placed it.
        boolean ownOrder = type == AlertType.ORDER_CREATED && order.getCreatedBy() != null
                && order.getCreatedBy().equals(agent.getUser());
        pushNotifier.notify(agent.getUser(), ownOrder ? null : agent.getFcmToken(), type, title, message,
                referenceId, referenceType);
    }
}
