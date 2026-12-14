package com.ebee.order.service;

import com.ebee.common.security.SecurityService;
import com.ebee.customer.service.CustomerService;
import com.ebee.order.repository.OrderRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;

import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CustomerOrderPageAccessTest {

    @Mock(answer = Answers.RETURNS_DEEP_STUBS) private OrderRepository orderRepository;
    @Mock private CustomerService customerService;
    @Mock private SecurityService securityService;
    @Mock private com.ebee.order.mapper.OrderMapper orderMapper;
    @InjectMocks private OrderQueryService orderQueryService;

    @Test
    void anAgentDoesNotGetEveryAgentsOrdersForACustomer() {
        when(securityService.isAdmin()).thenReturn(false);

        UUID agentUserId = UUID.randomUUID();
        UUID customerId = UUID.randomUUID();
        when(securityService.getCurrentUserId()).thenReturn(agentUserId);

        orderQueryService.getCustomerOrdersPaginated(customerId, PageRequest.of(0, 10));

        verify(orderRepository).findByCustomerIdAndAgentUserId(customerId, agentUserId, PageRequest.of(0, 10));

        verify(orderRepository, never()).findByCustomerIdWithDetailsFull(any(), any());
    }
}
