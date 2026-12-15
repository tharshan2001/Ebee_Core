package com.ebee.trip.service;

import com.ebee.customer.entity.Customer;
import com.ebee.notification.NotificationPort;
import com.ebee.order.entity.Order;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DeliveryArrangedNoticeTest {

    private final NotificationPort port = mock(NotificationPort.class);
    private final DeliveryArrangedNotice notice = new DeliveryArrangedNotice(port);

    @Test
    void tellsTheCustomerWhenTheOrderJoinsATrip() {
        Customer customer = mock(Customer.class);
        when(customer.getFirstName()).thenReturn("Saman");
        Order order = mock(Order.class);
        when(order.getCustomer()).thenReturn(customer);
        when(order.getOrderNumber()).thenReturn("ORD-1042");

        notice.send(order);

        verify(port).notifyCustomer(eq(customer), eq("Delivery arranged: ORD-1042"),
                eq("delivery-assigned-customer"), any(Map.class), eq(Set.of()));
    }

    @Test
    void saysNothingForAnOrderWithoutACustomer() {
        Order order = mock(Order.class);
        notice.send(order);
        verify(port, never()).notifyCustomer(any(Customer.class), anyString(), anyString(), any(Map.class), any(Set.class));
    }
}
