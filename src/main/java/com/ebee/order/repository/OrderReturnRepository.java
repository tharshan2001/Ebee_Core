package com.ebee.order.repository;

import com.ebee.order.entity.OrderReturn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface OrderReturnRepository extends JpaRepository<OrderReturn, UUID> {

    List<OrderReturn> findByOrderId(UUID orderId);
}
