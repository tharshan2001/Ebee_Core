package com.ebee.expense.dto;

import com.ebee.common.json.PrivateFile;
import com.ebee.expense.enums.ExpenseCategory;
import com.ebee.expense.enums.ExpenseStatus;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
public class ExpenseResponse {

    private UUID id;
    private ExpenseCategory category;
    private BigDecimal amount;
    private String description;
    @PrivateFile("expenses/")
    private String receiptUrl;
    private LocalDate dateIncurred;
    private ExpenseStatus status;

    @JsonProperty("date")
    public LocalDate getDate() {
        return dateIncurred;
    }

    private UUID createdById;
    private String createdByEmail;
    private String createdByName;

    private UUID driverId;
    private String driverName;

    private UUID approvedById;
    private String approvedByName;
    private LocalDateTime approvedAt;
    private String rejectionReason;

    private LocalDateTime paidAt;
    private String paymentReference;

    private UUID tripId;
    private UUID orderId;
    private String orderNumber;
    private String orderStatus;
    private String customerName;
    private BigDecimal orderTotal;
    /** Money received on the order, without its discount. */
    private BigDecimal orderPaid;
    private BigDecimal orderDiscount;
    private BigDecimal orderOutstanding;
    /** A discount's reason, or why it was taken back. */
    private String discountNote;
    /** What is left of a discount after the parts taken back; null on every other expense. */
    private BigDecimal discountLeft;
    /** Set when this takes back (part of) the discount with this id. */
    private UUID correctsId;
    private String tripName;
    private BigDecimal distanceKm;
    private BigDecimal litres;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
