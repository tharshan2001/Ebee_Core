package com.ebee.order.dto;

import com.ebee.common.json.PrivateFile;
import com.ebee.delivery.enums.DeliveryStatus;
import com.ebee.order.enums.OrderSource;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentMethod;
import com.ebee.order.enums.PaymentStatus;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
public class OrderResponse {

    private UUID id;
    private String orderNumber;
    private UUID agentId;
    private String agentCode;
    private String agentName;
    private UUID customerId;
    private String customerName;
    private String customerPhone;
    private BigDecimal totalAmount;
    private BigDecimal deliveryFee;
    private String voucherCode;
    private BigDecimal voucherDiscount;
    /** VAT included in totalAmount. */
    private BigDecimal taxTotal;
    private java.util.UUID locationId;
    private String locationName;
    private OrderStatus status;
    private PaymentMethod paymentMethod;
    private PaymentStatus paymentStatus;
    private BigDecimal paidAmount;
    /** The part of paidAmount that is a bill discount, not money received. */
    private BigDecimal billDiscount;
    private LocalDateTime paidAt;
    private BigDecimal outstandingBalance;
    private String notes;
    private UUID createdById;
    private String createdByName;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<OrderItemResponse> items;

    private String district;
    private DeliveryStatus deliveryStatus;
    private int failedDeliveryAttempts;
    private UUID deliveryAssignedToId;
    private String deliveryAssignedToName;
    private LocalDate deliveryScheduledDate;
    private String deliveryNotes;
    private String deliveryFailureReason;
    @PrivateFile("deliveries/")
    private String deliveryPhotoUrl;
    @PrivateFile("deliveries/")
    private String deliverySignatureUrl;
    private String driverNotes;
    private LocalDateTime deliveredAt;
    private OrderSource orderSource;
}
