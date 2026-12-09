package com.ebee.order.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * One item return, dated when it happened. {@code netAmount} is the value returned without VAT and
 * {@code costAmount} the cost of the goods taken back; reports use them to show a return in the month it
 * happened.
 */
@Entity
@Table(name = "order_returns")
public class OrderReturn {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "order_id", nullable = false)
    private UUID orderId;

    @Column(name = "net_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal netAmount;

    @Column(name = "cost_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal costAmount;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected OrderReturn() {
    }

    public OrderReturn(UUID orderId, BigDecimal netAmount, BigDecimal costAmount) {
        this.orderId = orderId;
        this.netAmount = netAmount;
        this.costAmount = costAmount;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public BigDecimal getNetAmount() { return netAmount; }
    public BigDecimal getCostAmount() { return costAmount; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
