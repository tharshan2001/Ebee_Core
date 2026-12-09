package com.ebee.order.service;

import com.ebee.common.security.SecurityService;
import com.ebee.order.entity.Order;
import org.springframework.security.access.AccessDeniedException;

/**
 * Who may touch an order: admins any order; an agent only the orders placed under their own agent
 * record. The controllers only check the role, so every service that loads an order for a caller
 * must call this.
 */
final class OrderAccess {

    private OrderAccess() {
    }

    static boolean canAccess(Order order, SecurityService securityService) {
        if (securityService.isAdmin()) {
            return true;
        }
        var agent = order.getAgent();
        var currentUserId = securityService.getCurrentUserId();
        return agent != null && agent.getUser() != null && currentUserId != null
                && currentUserId.equals(agent.getUser().getId());
    }

    static void require(Order order, SecurityService securityService) {
        if (!canAccess(order, securityService)) {
            throw new AccessDeniedException("You can only access orders placed under your own agent account");
        }
    }
}
