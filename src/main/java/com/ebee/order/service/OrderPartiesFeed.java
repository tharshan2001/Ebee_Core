package com.ebee.order.service;

import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.order.entity.Order;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.order.repository.OrderRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tells the agent and the customer of an order that it changed, so their open screens load it again.
 * Only the id is sent, on each one's own queue.
 */
@Component
public class OrderPartiesFeed {

    public static final String DESTINATION = "/queue/orders";
    /** How a shop customer is named on the socket; no staff email can look like this. */
    public static final String CUSTOMER_PREFIX = "customer:";
    private static final Logger log = LoggerFactory.getLogger(OrderPartiesFeed.class);

    private final SimpMessagingTemplate messaging;
    private final OrderRepository orders;

    public OrderPartiesFeed(SimpMessagingTemplate messaging, OrderRepository orders) {
        this.messaging = messaging;
        this.orders = orders;
    }

    @EventListener
    public void onOrderStatus(OrderStatusChangedEvent event) {
        tell(event.getOrder());
    }

    @EventListener
    public void onDeliveryStatus(DeliveryStatusChangedEvent event) {
        orders.findById(event.getOrderId()).ifPresent(this::tell);
    }

    private void tell(Order order) {
        List<String> names = new ArrayList<>();
        if (order.getAgent() != null && order.getAgent().getUser() != null) {
            names.add(order.getAgent().getUser().getEmail());
        }
        if (order.getCustomer() != null) {
            names.add(CUSTOMER_PREFIX + order.getCustomer().getPhoneNumber());
        }
        Map<String, String> message = Map.of("id", order.getId().toString());
        Runnable send = () -> names.forEach(name -> {
            try {
                messaging.convertAndSendToUser(name, DESTINATION, message);
            } catch (Exception e) {
                log.warn("Failed to announce order {}: {}", message.get("id"), e.getMessage());
            }
        });
        // Only once the change is saved, or the screen would load the old one.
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
