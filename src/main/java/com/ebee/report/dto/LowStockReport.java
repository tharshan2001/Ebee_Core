package com.ebee.report.dto;

import java.math.BigDecimal;
import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class LowStockReport {
    /** One row per product and location, so a product can be listed twice. */
    private UUID inventoryId;
    private String locationName;
    private UUID productId;
    private String productName;
    private String itemCode;
    /** On the shelf and not promised to an order. */
    private BigDecimal currentStock;
    private BigDecimal reorderLevel;
    private BigDecimal shortfall;
    /** When it last went from enough to low. */
    private java.time.LocalDateTime lowSince;
}
