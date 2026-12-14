package com.ebee.inventory.dto;

import com.ebee.common.json.AdminOnly;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record InventoryLayerResponse(
    UUID id,
    UUID inventoryId,
    BigDecimal quantity,
    BigDecimal remainingQuantity,
    @AdminOnly
    BigDecimal unitCost,
    LocalDateTime receivedAt
) {}
