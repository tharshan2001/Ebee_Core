package com.ebee.inventory.mapper;

import com.ebee.inventory.dto.InventoryResponse;
import com.ebee.inventory.entity.Inventory;
import org.springframework.stereotype.Component;

@Component
public class InventoryMapper {

    public InventoryResponse toResponse(Inventory inventory) {
        if (inventory == null) {
            return null;
        }

        java.math.BigDecimal availableQty = inventory.getQuantity().subtract(inventory.getReservedQuantity());
        boolean isLowStock = inventory.getReorderLevel() != null && availableQty.compareTo(inventory.getReorderLevel()) <= 0;

        return InventoryResponse.builder()
                .id(inventory.getId())
                .productId(inventory.getProduct().getId())
                .productName(inventory.getProduct().getName())
                .productItemCode(inventory.getProduct().getItemCode())
                .unitId(inventory.getProduct().getUnitId())
                .locationId(inventory.getLocation() != null ? inventory.getLocation().getId() : null)
                .locationName(inventory.getLocation() != null ? inventory.getLocation().getName() : null)
                .quantity(inventory.getQuantity())
                .reservedQuantity(inventory.getReservedQuantity())
                .availableQuantity(availableQty)
                .reorderLevel(inventory.getReorderLevel())
                .averageCost(inventory.getAverageCost())
                .isLowStock(isLowStock)
                .createdAt(inventory.getCreatedAt())
                .updatedAt(inventory.getUpdatedAt())
                .build();
    }

    /**
     * One summary across every location (what product screens show). Average cost is weighted by
     * quantity; low stock if any location is at or below its reorder level.
     */
    public InventoryResponse toProductSummary(java.util.Collection<Inventory> rows) {
        if (rows == null || rows.isEmpty()) {
            return null;
        }
        if (rows.size() == 1) {
            return toResponse(rows.iterator().next());
        }
        Inventory any = rows.iterator().next();
        java.math.BigDecimal qty = java.math.BigDecimal.ZERO;
        java.math.BigDecimal reserved = java.math.BigDecimal.ZERO;
        boolean low = false;
        java.math.BigDecimal value = java.math.BigDecimal.ZERO;
        java.time.LocalDateTime updated = null;
        for (Inventory i : rows) {
            qty = qty.add(i.getQuantity());
            reserved = reserved.add(i.getReservedQuantity());
            value = value.add(i.getAverageCost().multiply(i.getQuantity()));
            java.math.BigDecimal available = i.getQuantity().subtract(i.getReservedQuantity());
            low |= i.getReorderLevel() != null && available.compareTo(i.getReorderLevel()) <= 0;
            if (updated == null || (i.getUpdatedAt() != null && i.getUpdatedAt().isAfter(updated))) {
                updated = i.getUpdatedAt();
            }
        }
        return InventoryResponse.builder()
                .productId(any.getProduct().getId())
                .productName(any.getProduct().getName())
                .productItemCode(any.getProduct().getItemCode())
                .unitId(any.getProduct().getUnitId())
                .locationName("All locations")
                .quantity(qty)
                .reservedQuantity(reserved)
                .availableQuantity(qty.subtract(reserved))
                .averageCost(qty.signum() > 0 ? value.divide(qty, 4, java.math.RoundingMode.HALF_UP)
                        : java.math.BigDecimal.ZERO)
                .isLowStock(low)
                .updatedAt(updated)
                .build();
    }
}
