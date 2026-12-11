package com.ebee.delivery.service;

import com.ebee.agent.entity.Agent;
import com.ebee.alert.enums.AlertType;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.notification.DriverNotifier;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.PushRequest;
import com.ebee.order.entity.Order;
import com.ebee.user.entity.User;
import com.ebee.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.mockito.Spy;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** A finished or failed delivery reaches the agent who sold the order, in the app and on the phone. */
class DeliveryAgentAlertTest {

    private final NotificationPort port = mock(NotificationPort.class);

    @Mock private UserRepository userRepository;
    @Spy private NotificationPort notificationPort = port;
    @Spy private DriverNotifier pushNotifier = new DriverNotifier(port);
    @InjectMocks private DeliveryService deliveryService;

    private final User agentUser = User.builder().id(UUID.randomUUID()).email("a@ebee.test").build();

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        when(userRepository.findByRoleIn(any())).thenReturn(List.of());
    }

    private Order order(User createdBy) {
        Agent agent = Agent.builder().user(agentUser).fcmToken("phone").build();
        return Order.builder().id(UUID.randomUUID()).orderNumber("T-1").agent(agent).createdBy(createdBy).build();
    }

    @Test
    void deliveredIsAlertedAndPushed() {
        Order order = order(agentUser);

        deliveryService.sendDeliveryStatusNotification(order, DeliveryStatus.DELIVERED);

        verify(port).createInternalAlert(eq(agentUser), anyString(), anyString(),
                eq(AlertType.ORDER_STATUS_CHANGED), eq(order.getId()), eq("order"));
        ArgumentCaptor<PushRequest> push = ArgumentCaptor.forClass(PushRequest.class);
        verify(port).sendPush(push.capture());
        assertThat(push.getValue().token()).isEqualTo("phone");
    }

    @Test
    void aFailureOnTheAgentsOwnOrderAlertsThemOnce() {
        deliveryService.sendDeliveryStatusNotification(order(agentUser), DeliveryStatus.FAILED);

        verify(port, times(1)).createInternalAlert(eq(agentUser), anyString(), anyString(),
                eq(AlertType.DELIVERY_FAILED), any(), eq("order"));
        verify(port).sendPush(any());
    }

    @Test
    void aFailureOnAnOfficeOrderReachesBothTheOfficeAndTheAgent() {
        User office = User.builder().id(UUID.randomUUID()).build();

        deliveryService.sendDeliveryStatusNotification(order(office), DeliveryStatus.FAILED);

        verify(port).createInternalAlert(eq(office), anyString(), anyString(), any(), any(), anyString());
        verify(port).createInternalAlert(eq(agentUser), anyString(), anyString(), any(), any(), anyString());
    }

    @Test
    void stepsOnTheWayAreNotAlerted() {
        deliveryService.sendDeliveryStatusNotification(order(agentUser), DeliveryStatus.IN_TRANSIT);

        verify(port, never()).sendPush(any());
    }
}
