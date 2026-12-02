package com.ebee.report.dto;

import java.math.BigDecimal;
import lombok.Builder;
import lombok.Data;

import java.util.UUID;

@Data
@Builder
public class LowStockReport {
    private UUID productId;
    private String productName;
    private String itemCode;
    private BigDecimal currentStock;
    private BigDecimal reorderLevel;
    private BigDecimal shortfall;
}
