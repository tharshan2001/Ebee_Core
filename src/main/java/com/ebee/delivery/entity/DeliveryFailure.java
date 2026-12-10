package com.ebee.delivery.entity;

import jakarta.persistence.*;

import java.time.LocalDateTime;
import java.util.UUID;

/** One failed delivery attempt. Written when it happens and kept whatever the order does next. */
@Entity
@Table(name = "delivery_failures")
public class DeliveryFailure {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "driver_user_id")
    private UUID driverUserId;

    @Column(columnDefinition = "TEXT")
    private String reason;

    @Column(name = "failed_at", nullable = false)
    private LocalDateTime failedAt;

    protected DeliveryFailure() {
    }

    public DeliveryFailure(UUID orderId, UUID driverUserId, String reason) {
        this.orderId = orderId;
        this.driverUserId = driverUserId;
        this.reason = reason;
        this.failedAt = LocalDateTime.now();
    }

    public UUID getOrderId() { return orderId; }
    public UUID getDriverUserId() { return driverUserId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
}
