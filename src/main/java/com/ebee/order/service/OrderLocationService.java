package com.ebee.order.service;

import com.ebee.common.dto.GeoPoint;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.order.dto.OrderLocationResponse;
import com.ebee.order.entity.Order;
import com.ebee.order.repository.OrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class OrderLocationService {

    private static final int FAR_METRES = 500;

    private final OrderRepository orders;

    @Transactional(readOnly = true)
    public OrderLocationResponse of(UUID orderId) {
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new ResourceNotFoundException("Order", "id", orderId));
        boolean far = order.getDeliveryLatitude() != null && order.getDeliveredLatitude() != null
                && GeoPoint.metresBetween(order.getDeliveryLatitude(), order.getDeliveryLongitude(),
                order.getDeliveredLatitude(), order.getDeliveredLongitude()) > FAR_METRES;
        return new OrderLocationResponse(order.getDeliveryLatitude(), order.getDeliveryLongitude(),
                order.getDeliveryAccuracy(), order.getDeliveryLocationSource(), order.getDeliveryLocatedAt(),
                order.getDeliveredLatitude(), order.getDeliveredLongitude(),
                order.getDeliveredAccuracy(), far);
    }
}
