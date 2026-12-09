package com.ebee.stock.enums;

public enum StockMovementType {
    IN,
    OUT,
    ADJUSTMENT,
    RETURN,
    DAMAGE,
    PURCHASE,
    RESERVE,
    RELEASE,
    /** Leaving a location on a stock transfer. */
    TRANSFER_OUT,
    /** Arriving at a location from a stock transfer. */
    TRANSFER_IN,
    /** Expired stock written off. */
    EXPIRED,
    /** Stock on hand when the business started using the system (import). */
    OPENING,
    /** Ingredients used by a production run. */
    PRODUCTION_OUT,
    /** Finished goods made by a production run. */
    PRODUCTION_IN,
    /** Goods sent back to a supplier. */
    PURCHASE_RETURN
}
