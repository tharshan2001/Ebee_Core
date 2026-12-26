package com.ebee.order.entity;

import com.ebee.customer.entity.LocationSource;
import com.ebee.common.live.LiveFeed;
import com.ebee.common.live.LiveFeedListener;
import com.ebee.agent.entity.Agent;
import com.ebee.common.enums.District;
import com.ebee.customer.entity.Customer;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.user.entity.User;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@EntityListeners(LiveFeedListener.class)
@Table(name = "orders")
@Getter
@Setter
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Order implements LiveFeed {

    @Override
    public String liveTopic() {
        return "/topic/order-changes";
    }


    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @EqualsAndHashCode.Include
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "agent_id")
    private Agent agent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by")
    private User createdBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "customer_id")
    private Customer customer;

    @Column(name = "order_number", nullable = false, unique = true)
    private String orderNumber;

    @Column(name = "total_amount", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal totalAmount = BigDecimal.ZERO;

    /** Charged on online orders; part of totalAmount. */
    @Column(name = "delivery_fee", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal deliveryFee = BigDecimal.ZERO;

    @Column(name = "voucher_code", length = 30)
    private String voucherCode;

    /** Already taken off the line prices; kept to show on the order. */
    @Column(name = "voucher_discount", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal voucherDiscount = BigDecimal.ZERO;

    /** VAT contained in totalAmount (0 when VAT is off). Net sales = totalAmount − taxTotal. */
    @Column(name = "tax_total", nullable = false, precision = 12, scale = 2)
    private BigDecimal taxTotal;

    public BigDecimal getTaxTotal() {
        return taxTotal == null ? BigDecimal.ZERO : taxTotal;
    }

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private OrderStatus status = OrderStatus.PENDING;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method")
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_status", nullable = false)
    @Builder.Default
    private PaymentStatus paymentStatus = PaymentStatus.UNPAID;

    @Column(name = "paid_amount", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal paidAmount = BigDecimal.ZERO;

    /** The part of {@link #paidAmount} that is a bill discount, not money received. */
    @Column(name = "bill_discount", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal billDiscount = BigDecimal.ZERO;

    @Column(name = "paid_at")
    private LocalDateTime paidAt;

    @Column(name = "outstanding_balance", nullable = false, precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal outstandingBalance = BigDecimal.ZERO;

    @Column(columnDefinition = "TEXT")
    private String notes;

    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 30)
    @Builder.Default
    private List<OrderItem> items = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "delivered_at")
    private LocalDateTime deliveredAt;

    /** Where this order is to go, if the customer or an earlier delivery pinned it. */
    private Double deliveryLatitude;
    private Double deliveryLongitude;
    private Integer deliveryAccuracy;

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_location_source", length = 10)
    private LocationSource deliveryLocationSource;

    @Column(name = "delivery_located_at")
    private LocalDateTime deliveryLocatedAt;

    /** Where the driver was when they completed it. */
    private Double deliveredLatitude;
    private Double deliveredLongitude;
    private Integer deliveredAccuracy;

    @Transient
    public String getDistrict() {
        if (customer == null || customer.getAddress() == null) {
            return null;
        }
        District d = customer.getAddress().getDistrict();
        return d != null ? d.getDisplayName() : null;
    }

    @Enumerated(EnumType.STRING)
    @Column(name = "delivery_status")
    private DeliveryStatus deliveryStatus;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "delivery_assigned_to")
    private User deliveryAssignedTo;

    @Column(name = "delivery_scheduled_date")
    private LocalDate deliveryScheduledDate;

    @Column(name = "delivery_notes", columnDefinition = "TEXT")
    private String deliveryNotes;

    @Column(name = "delivery_failure_reason", columnDefinition = "TEXT")
    private String deliveryFailureReason;

    @Column(name = "delivery_photo_url", length = 500)
    private String deliveryPhotoUrl;

    @Column(name = "delivery_signature_url", length = 500)
    private String deliverySignatureUrl;

    @Column(name = "driver_notes", columnDefinition = "TEXT")
    private String driverNotes;

    @Enumerated(EnumType.STRING)
    @Column(name = "order_source", nullable = false)
    @Builder.Default
    private OrderSource orderSource = OrderSource.AGENT;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "trip_id")
    private com.ebee.trip.entity.Trip trip;

    /** Location the order's stock comes from (and goes back to on returns). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "location_id")
    private com.ebee.location.entity.Location location;

    @PrePersist
    @PreUpdate
    public void validate() {
        if (taxTotal == null) {
            taxTotal = BigDecimal.ZERO;
        }
        if (agent == null && customer == null) {
            throw new IllegalArgumentException("Order must have at least an agent or a customer");
        }
    }

    /** Failed delivery attempts so far; the details are in {@code delivery_failures}. */
    @Column(name = "failed_delivery_attempts", nullable = false)
    @Builder.Default
    private int failedDeliveryAttempts = 0;

    /** Optimistic lock: a concurrent update of the same row fails instead of overwriting (column added in V71). */
    @jakarta.persistence.Version
    @Column(nullable = false)
    private Long version;
}
