package com.ebee.shop.service;

import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.PushRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.order.repository.OrderRepository;
import com.ebee.shop.repository.CustomerSessionRepository;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Pushes a customer's order progress to the phones they are signed in to the shop on. */
@Component
public class CustomerNotifier {

    private final CustomerSessionRepository sessions;
    private final OrderRepository orders;
    private final NotificationPort notifications;

    public CustomerNotifier(CustomerSessionRepository sessions, OrderRepository orders,
                            NotificationPort notifications) {
        this.sessions = sessions;
        this.orders = orders;
        this.notifications = notifications;
    }

    @EventListener
    public void onOrderStatus(OrderStatusChangedEvent event) {
        if (event.isCreated() || event.getNewStatus() == event.getPreviousStatus()) {
            return;
        }
        Order order = event.getOrder();
        switch (event.getNewStatus()) {
            case CONFIRMED -> tell(order, "Order confirmed", "is being packed.");
            case SHIPPED -> onTheWay(order);
            case DELIVERED -> tell(order, "Order delivered", "has been delivered. Thank you.");
            case CANCELLED -> tell(order, "Order cancelled", "was cancelled.");
            default -> { }
        }
    }

    /** A driver taking an order out does not change the order's own status. */
    @EventListener
    public void onDeliveryStatus(DeliveryStatusChangedEvent event) {
        DeliveryStatus now = event.getNewStatus();
        boolean left = now == DeliveryStatus.PICKED_UP
                || (now == DeliveryStatus.IN_TRANSIT && event.getPreviousStatus() != DeliveryStatus.PICKED_UP);
        if (left && event.getPreviousStatus() != now) {
            orders.findById(event.getOrderId()).ifPresent(this::onTheWay);
        }
    }

    private void onTheWay(Order order) {
        tell(order, "Order on the way", "is on the way. Keep your phone near you.");
    }

    private void tell(Order order, String title, String what) {
        if (order.getCustomer() == null) {
            return;
        }
        List<String> tokens = sessions.findPushTokens(order.getCustomer().getPhoneNumber(), LocalDateTime.now());
        if (tokens.isEmpty()) {
            return;
        }
        String body = "Your order " + order.getOrderNumber() + " " + what;
        Map<String, String> data = Map.of("type", "order_status", "referenceId", order.getId().toString());
        // Only once the change is saved: the app reads the order again when the message lands.
        Runnable send = () -> tokens.forEach(
                token -> notifications.sendPush(new PushRequest(token, title, body, data)));
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    send.run();
                }
            });
        } else {
            send.run();
        }
    }
}
