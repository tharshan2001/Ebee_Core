package com.ebee.order.dto;

import com.ebee.order.enums.PaymentMethod;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

@Data
public class OrderRequest {

    private String agentCode;

    @NotBlank(message = "Customer phone number is required")
    @Pattern(regexp = "^0\\d{9}$", message = "Phone must be 10 digits starting with 0")
    private String customerPhoneNumber;

    @NotNull(message = "Payment method is required")
    private PaymentMethod paymentMethod;

    private String notes;

    @NotEmpty(message = "Order must contain at least one item")
    @Valid
    private List<OrderItemRequest> items;

    private BigDecimal paidAmount;

    /** On a CREDIT order, how paidAmount was actually paid, so that it reaches a cash or bank account. */
    private PaymentMethod paidMethod;

    private String chequeNumber;

    /** Account an upfront payment went into; null = default for the payment method. */
    private java.util.UUID accountId;

    /** Location to ship from; null = the agent's home location, else the default location. */
    private java.util.UUID locationId;

    private String proofFileUrl;

    /** A flat discount on the whole bill, in LKR, given by the office as the order is placed. */
    @Positive(message = "The bill discount must be more than zero")
    private BigDecimal billDiscount;

    /** Why the bill discount is given; needed with it. */
    @Size(max = 255, message = "The reason must be 255 characters or less")
    private String billDiscountReason;
}
