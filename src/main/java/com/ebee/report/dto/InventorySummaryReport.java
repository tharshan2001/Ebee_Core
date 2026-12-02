package com.ebee.report.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class InventorySummaryReport {
    private java.math.BigDecimal totalStockQty;
    private BigDecimal totalStockValue;
    private Long lowStockCount;
    private Long outOfStockCount;
}
