package com.ebee.order.repository;

import com.ebee.order.entity.Payment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {

    List<Payment> findByOrderIdOrderByCreatedAtAsc(UUID orderId);

    /** What one cheque of a customer paid and that still counts: it can have settled several orders. */
    @Query("SELECT p FROM Payment p WHERE p.paymentMethod = com.ebee.order.enums.PaymentMethod.CHEQUE "
            + "AND p.bouncedOn IS NULL AND TRIM(p.chequeNumber) = :chequeNumber "
            + "AND p.orderId IN (SELECT o.id FROM Order o WHERE o.customer.id = :customerId) ORDER BY p.createdAt, p.id")
    List<Payment> findByCheque(@Param("customerId") UUID customerId, @Param("chequeNumber") String chequeNumber);

    /** 0 when it was marked already, so a cheque can't be taken back twice. */
    @org.springframework.data.jpa.repository.Modifying
    @Query("UPDATE Payment p SET p.bouncedOn = :date WHERE p.id = :id AND p.bouncedOn IS NULL")
    int markBounced(@Param("id") UUID id, @Param("date") java.time.LocalDate date);

    @Query("SELECT COALESCE(SUM(p.amount), 0) FROM Payment p WHERE p.orderId = :orderId")
    java.math.BigDecimal sumAmountByOrderId(@Param("orderId") UUID orderId);
}
