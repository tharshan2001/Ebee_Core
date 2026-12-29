package com.ebee.accounting.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Added to the profit figures of the day it is booked on; see ProfitCorrectionService. */
@Entity
@Table(name = "profit_corrections")
public class ProfitCorrection {

    public enum Kind { REVENUE, COST, COMMISSION, EXPENSE }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "booked_at", nullable = false)
    private LocalDateTime bookedAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Kind kind;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;

    /** Expenses only: the category it counts under. */
    @Column(length = 40)
    private String category;

    /** Sales only: whose customer and channel the amount belongs to. */
    @Column(name = "order_id")
    private UUID orderId;

    /** The order, commission or expense that changed. */
    @Column(name = "reference_id", nullable = false)
    private UUID referenceId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected ProfitCorrection() {
    }

    public ProfitCorrection(Kind kind, LocalDateTime bookedAt, BigDecimal amount, String category, UUID orderId, UUID referenceId) {
        this.kind = kind;
        this.bookedAt = bookedAt;
        this.amount = amount;
        this.category = category;
        this.orderId = orderId;
        this.referenceId = referenceId;
    }

    public UUID getId() { return id; }
    public LocalDateTime getBookedAt() { return bookedAt; }
    public Kind getKind() { return kind; }
    public BigDecimal getAmount() { return amount; }
    public String getCategory() { return category; }
    public UUID getOrderId() { return orderId; }
    public UUID getReferenceId() { return referenceId; }
}
