package com.ebee.combo.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class ComboRequest {

    @NotBlank(message = "Combo name is required")
    private String name;

    private String description;

    @jakarta.validation.constraints.Size(max = 50, message = "Item code must not exceed 50 characters")
    private String itemCode;

    /** Fixed selling price; omit for the sum of the products' prices. */
    @jakarta.validation.constraints.DecimalMin(value = "0", message = "Selling price cannot be negative")
    private java.math.BigDecimal sellingPrice;

    private java.math.BigDecimal profitPercent;

    @NotEmpty(message = "Combo must contain at least one item")
    @Valid
    private List<ComboItemRequest> items;

    @Valid
    private ComboRuleRequest rule;
}
