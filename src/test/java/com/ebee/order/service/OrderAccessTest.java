package com.ebee.order.service;

import com.ebee.agent.entity.Agent;
import com.ebee.common.security.SecurityService;
import com.ebee.order.entity.Order;
import com.ebee.order.mapper.OrderMapper;
import com.ebee.order.repository.OrderRepository;
import com.ebee.user.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Any agent used to be able to read and pay any order: the controllers only checked the role. */
class OrderAccessTest {

    private final SecurityService securityService = mock(SecurityService.class);
    private final UUID me = UUID.randomUUID();

    private Order orderOf(UUID agentUserId) {
        Order order = new Order();
        order.setId(UUID.randomUUID());
        if (agentUserId != null) {
            User user = new User();
            user.setId(agentUserId);
            Agent agent = new Agent();
            agent.setUser(user);
            order.setAgent(agent);
        }
        return order;
    }

    private void actAsAgent() {
        when(securityService.isAdmin()).thenReturn(false);
        when(securityService.getCurrentUserId()).thenReturn(me);
    }

    @Test
    void admin_canAccessAnyOrder() {
        when(securityService.isAdmin()).thenReturn(true);
        assertThat(OrderAccess.canAccess(orderOf(UUID.randomUUID()), securityService)).isTrue();
        assertThat(OrderAccess.canAccess(orderOf(null), securityService)).isTrue();
    }

    @Test
    void agent_canAccessOwnOrderOnly() {
        actAsAgent();
        assertThat(OrderAccess.canAccess(orderOf(me), securityService)).isTrue();
        assertThat(OrderAccess.canAccess(orderOf(UUID.randomUUID()), securityService)).isFalse();
        assertThat(OrderAccess.canAccess(orderOf(null), securityService)).isFalse();
        assertThatThrownBy(() -> OrderAccess.require(orderOf(UUID.randomUUID()), securityService))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void agent_cannotReadAnotherAgentsOrder() {
        actAsAgent();
        OrderRepository orderRepository = mock(OrderRepository.class);
        OrderMapper orderMapper = mock(OrderMapper.class);
        OrderQueryService service = new OrderQueryService(orderRepository, null, orderMapper, securityService, null);
        Order theirs = orderOf(UUID.randomUUID());
        when(orderRepository.findByIdWithDetails(theirs.getId())).thenReturn(Optional.of(theirs));

        assertThatThrownBy(() -> service.getOrderById(theirs.getId())).isInstanceOf(AccessDeniedException.class);
        verify(orderMapper, never()).toResponse(any());
    }

    @Test
    void agent_seesOnlyOwnOrdersForACustomer() {
        actAsAgent();
        OrderRepository orderRepository = mock(OrderRepository.class);
        OrderMapper orderMapper = mock(OrderMapper.class);
        com.ebee.customer.service.CustomerService customerService = mock(com.ebee.customer.service.CustomerService.class);
        OrderQueryService service = new OrderQueryService(orderRepository, null, orderMapper, securityService, customerService);
        Order mine = orderOf(me);
        Order theirs = orderOf(UUID.randomUUID());
        UUID customerId = UUID.randomUUID();
        when(orderRepository.findByCustomerIdWithDetails(customerId)).thenReturn(List.of(mine, theirs));

        service.getOrdersByCustomerId(customerId);

        verify(orderMapper).toResponseList(List.of(mine));
    }
}
