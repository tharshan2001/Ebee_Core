package com.ebee.delivery.repository;

import com.ebee.delivery.entity.DeliveryFailure;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DeliveryFailureRepository extends JpaRepository<DeliveryFailure, UUID> {

    Optional<DeliveryFailure> findFirstByOrderIdOrderByFailedAtDesc(UUID orderId);

    /** Rows: [order id, when its latest attempt failed]. */
    @Query("SELECT f.orderId, MAX(f.failedAt) FROM DeliveryFailure f WHERE f.orderId IN :orderIds GROUP BY f.orderId")
    List<Object[]> findLatestByOrderIds(@Param("orderIds") List<UUID> orderIds);

    long countByDriverUserId(UUID driverUserId);

    long countByDriverUserIdAndFailedAtBetween(UUID driverUserId, LocalDateTime start, LocalDateTime end);

    long countByFailedAtGreaterThanEqualAndFailedAtLessThan(LocalDateTime start, LocalDateTime end);

    /** Rows: [driver user id, driver name, attempts]. */
    @Query("SELECT u.id, CONCAT(u.firstName, ' ', u.lastName), COUNT(f) FROM DeliveryFailure f, User u "
            + "WHERE u.id = f.driverUserId AND f.failedAt >= :start AND f.failedAt < :end "
            + "GROUP BY u.id, u.firstName, u.lastName")
    List<Object[]> countByDriver(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);

    /** Rows: [reason, attempts], most common first. */
    @Query("SELECT f.reason, COUNT(f) FROM DeliveryFailure f WHERE f.reason IS NOT NULL "
            + "AND f.failedAt >= :start AND f.failedAt < :end GROUP BY f.reason ORDER BY COUNT(f) DESC")
    List<Object[]> countByReason(@Param("start") LocalDateTime start, @Param("end") LocalDateTime end);
}
