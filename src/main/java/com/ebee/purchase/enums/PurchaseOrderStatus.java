package com.ebee.purchase.enums;

public enum PurchaseOrderStatus {
    /** Placed with the supplier; nothing received yet. Can be edited or cancelled. */
    ORDERED,
    PARTIALLY_RECEIVED,
    RECEIVED,
    RETURNED,
    CANCELLED
}
