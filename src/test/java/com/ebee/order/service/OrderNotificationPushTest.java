package com.ebee.order.service;

import com.ebee.agent.entity.Agent;
import com.ebee.notification.DriverNotifier;
import com.ebee.notification.NotificationPort;
import com.ebee.notification.model.PushRequest;
import com.ebee.order.entity.Order;
import com.ebee.user.entity.User;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Alerts about an agent's orders also reach the agent's phone. */
class OrderNotificationPushTest {

    private final NotificationPort port = mock(NotificationPort.class);
    private final OrderNotificationService service = new OrderNotificationService(port, new DriverNotifier(port));
    private final User agentUser = User.builder().id(UUID.randomUUID()).firstName("Test").build();

    private Order order(User createdBy, String token) {
        Agent agent = Agent.builder().user(agentUser).fcmToken(token).build();
        return Order.builder().id(UUID.randomUUID()).orderNumber("T-1").agent(agent).createdBy(createdBy).build();
    }

    @Test
    void cancellationIsPushedToTheAgentsPhone() {
        Order order = order(agentUser, "phone");

        service.sendOrderCancelled(order);

        ArgumentCaptor<PushRequest> push = ArgumentCaptor.forClass(PushRequest.class);
        verify(port).sendPush(push.capture());
        assertThat(push.getValue().token()).isEqualTo("phone");
        assertThat(push.getValue().data()).containsEntry("referenceId", order.getId().toString());
    }

    @Test
    void noPhoneMeansNoPush() {
        service.sendOrderCancelled(order(agentUser, null));

        verify(port, never()).sendPush(any());
    }

    @Test
    void theAgentIsNotToldAboutTheOrderTheyJustPlaced() {
        service.sendOrderCreated(order(agentUser, "phone"), null);

        verify(port, never()).sendPush(any());
    }

    @Test
    void anOrderTheOfficePlacesForThemIsPushed() {
        service.sendOrderCreated(order(User.builder().id(UUID.randomUUID()).build(), "phone"), null);

        verify(port).sendPush(any());
    }
}
