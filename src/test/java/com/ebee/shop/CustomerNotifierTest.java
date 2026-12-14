package com.ebee.shop;

import com.ebee.customer.entity.Customer;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.delivery.event.DeliveryStatusChangedEvent;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.PushRequest;
import com.ebee.order.entity.Order;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.event.OrderStatusChangedEvent;
import com.ebee.order.repository.OrderRepository;
import com.ebee.shop.repository.CustomerSessionRepository;
import com.ebee.shop.service.CustomerNotifier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerNotifierTest {

    private final CustomerSessionRepository sessions = mock(CustomerSessionRepository.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final NotificationPort notifications = mock(NotificationPort.class);
    private final CustomerNotifier notifier = new CustomerNotifier(sessions, orders, notifications);

    private Order order(OrderStatus status) {
        Customer customer = mock(Customer.class);
        when(customer.getPhoneNumber()).thenReturn("0771234567");
        Order order = mock(Order.class);
        when(order.getId()).thenReturn(UUID.randomUUID());
        when(order.getOrderNumber()).thenReturn("ORD-7");
        when(order.getStatus()).thenReturn(status);
        when(order.getCustomer()).thenReturn(customer);
        when(sessions.findPushTokens(eq("0771234567"), any())).thenReturn(List.of("phone-token"));
        return order;
    }

    @Test
    void confirmingTellsTheCustomerWhichOrder() {
        Order order = order(OrderStatus.CONFIRMED);

        notifier.onOrderStatus(new OrderStatusChangedEvent(this, order, OrderStatus.PENDING, LocalDateTime.now()));

        ArgumentCaptor<PushRequest> push = ArgumentCaptor.forClass(PushRequest.class);
        verify(notifications).sendPush(push.capture());
        assertThat(push.getValue().token()).isEqualTo("phone-token");
        assertThat(push.getValue().body()).isEqualTo("Your order ORD-7 is being packed.");
        assertThat(push.getValue().data()).containsEntry("referenceId", order.getId().toString());
    }

    @Test
    void placingAnOrderSendsNothing() {
        notifier.onOrderStatus(new OrderStatusChangedEvent(this, order(OrderStatus.PENDING), null, LocalDateTime.now()));

        verify(notifications, never()).sendPush(any());
    }

    @Test
    void leavingWithADriverIsToldOnce() {
        Order order = order(OrderStatus.PROCESSING);
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));

        when(order.getDeliveryStatus()).thenReturn(DeliveryStatus.PICKED_UP);
        notifier.onDeliveryStatus(new DeliveryStatusChangedEvent(
                this, order, DeliveryStatus.ASSIGNED, null, LocalDateTime.now()));
        when(order.getDeliveryStatus()).thenReturn(DeliveryStatus.IN_TRANSIT);
        notifier.onDeliveryStatus(new DeliveryStatusChangedEvent(
                this, order, DeliveryStatus.PICKED_UP, null, LocalDateTime.now()));

        verify(notifications).sendPush(any());
    }
}
