package com.ebee.combo.dto;

import com.ebee.common.json.AdminOnly;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
public class ComboResponse {

    private UUID id;
    private String name;
    private String description;
    private BigDecimal comboPrice;
    private String itemCode;
    /** The fixed price, or null when the price is the sum of the products' prices. */
    private BigDecimal sellingPrice;
    @AdminOnly
    private BigDecimal profitPercent;
    @AdminOnly
    private BigDecimal costTotal;
    /** How many of this combo current stock allows (default location), before any other orders. */
    private BigDecimal availableQuantity;
    private Boolean isActive;
    private List<ComboItemResponse> items;
    private ComboRuleResponse rule;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
