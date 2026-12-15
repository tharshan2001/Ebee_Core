package com.ebee.trip.service;

import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import com.ebee.order.util.OrderItemSummaryBuilder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Set;

/** Tells a customer their order has been put on a delivery trip. */
@Component
public class DeliveryArrangedNotice {

    private final NotificationPort notificationPort;

    public DeliveryArrangedNotice(NotificationPort notificationPort) {
        this.notificationPort = notificationPort;
    }

    public void send(Order order) {
        if (order.getCustomer() == null) {
            return;
        }
        Runnable send = () -> notificationPort.notifyCustomer(order.getCustomer(),
                "Delivery arranged: " + order.getOrderNumber(), "delivery-assigned-customer",
                Map.of("firstName", OrderItemSummaryBuilder.customerDisplayName(order.getCustomer()),
                        "orderNumber", order.getOrderNumber()),
                Set.of());
        // Nothing should go out if the change is rolled back.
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
