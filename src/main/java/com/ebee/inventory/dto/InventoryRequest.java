package com.ebee.inventory.dto;

import java.math.BigDecimal;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class InventoryRequest {

    @NotNull(message = "Product ID is required")
    private java.util.UUID productId;

    @NotNull(message = "Quantity is required")
    @DecimalMin(value = "0", message = "Quantity cannot be negative")
    @jakarta.validation.constraints.Digits(integer = 11, fraction = 3)
    private BigDecimal quantity;

    @DecimalMin(value = "0", message = "Reorder level cannot be negative")
    private BigDecimal reorderLevel;
}