package com.ebee.customer.enums;

public enum AdvanceReferenceType {
    ORDER_CANCELLED,
    ORDER_RETURNED,
    PAYMENT,
    REFUND,
    ADMIN_ADJUSTMENT,
    /** Money the customer paid ahead, or got back, without an order. */
    PAID_AHEAD
}
