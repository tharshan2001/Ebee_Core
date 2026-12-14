package com.ebee.inventory.dto;

import com.ebee.common.json.AdminOnly;
import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

@Data
@Builder
public class InventoryResponse {

    private UUID id;
    private UUID productId;
    private String productName;
    private String productItemCode;
    /** The unit this product's stock is counted in (units.id). */
    private java.util.UUID unitId;
    /** Null on a product-level summary across all locations. */
    private java.util.UUID locationId;
    private String locationName;
    private BigDecimal quantity;
    private BigDecimal reservedQuantity;
    private BigDecimal availableQuantity;
    private BigDecimal reorderLevel;
    @AdminOnly
    private BigDecimal averageCost;
    private Boolean isLowStock;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}