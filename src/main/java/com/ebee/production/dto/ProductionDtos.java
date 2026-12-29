package com.ebee.production.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Request and response records for recipes and production runs. */
public final class ProductionDtos {

    private ProductionDtos() {
    }

    public record IngredientInput(@NotNull UUID productId,
                                  @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantity,
                                  @DecimalMin("0") @DecimalMax("99.99") BigDecimal wastagePercent) {
    }

    /** finishedProductId is only used when creating; a recipe's finished product doesn't change. */
    public record RecipeRequest(UUID finishedProductId,
                                @NotNull @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal outputQuantity,
                                @DecimalMin("0") BigDecimal extraCost,
                                @Size(max = 2000) String notes,
                                Boolean active,
                                @NotEmpty @Size(max = 100) List<@Valid IngredientInput> ingredients) {
    }

    public record IngredientResponse(UUID productId, String productName, String productItemCode, BigDecimal quantity,
                                     BigDecimal wastagePercent, BigDecimal usedPerBatch, BigDecimal costEach, BigDecimal cost) {
    }

    public record RecipeResponse(UUID id, UUID finishedProductId, String finishedProductName, String finishedProductItemCode,
                                 BigDecimal outputQuantity, BigDecimal extraCost, String notes, boolean active,
                                 List<IngredientResponse> ingredients, BigDecimal costPerBatch, BigDecimal costPerUnit) {
    }

    /** What a run of {@code batches} would take: needed against what is in stock at the location. */
    public record NeedRow(UUID productId, String productName, String productItemCode, BigDecimal needed, BigDecimal inStock,
                          boolean isShort, BigDecimal estimatedCost) {
    }

    public record NeedsResponse(List<NeedRow> rows, BigDecimal plannedQuantity, BigDecimal ingredientCost, BigDecimal labourCost,
                                BigDecimal totalCost) {
    }

    /** locationId empty = default; runDate empty = today; quantityMade empty = the planned quantity; lot empty = the ref no. */
    public record RunRequest(@NotNull UUID recipeId,
                             @NotNull @DecimalMin("0.001") @Digits(integer = 6, fraction = 3) BigDecimal batches,
                             UUID locationId,
                             LocalDate runDate,
                             @DecimalMin("0.001") @Digits(integer = 11, fraction = 3) BigDecimal quantityMade,
                             @DecimalMin("0") BigDecimal extraCost,
                             @Size(max = 50) String lotNumber,
                             LocalDate expiryDate,
                             @Size(max = 2000) String notes,
                             /* The cost price the admin approved for the finished product; empty keeps the current one. */
                             @Positive(message = "Cost price must be positive") @Digits(integer = 8, fraction = 2) BigDecimal newCostPrice) {
    }

    public record RunSummary(UUID id, String refNo, LocalDate runDate, UUID recipeId, UUID finishedProductId,
                             String finishedProductName, UUID locationId, String locationName, BigDecimal batches,
                             BigDecimal plannedQuantity, BigDecimal quantityMade, BigDecimal quantityLost, BigDecimal totalCost,
                             BigDecimal unitCost, String lotNumber, LocalDate expiryDate, LocalDateTime createdAt) {
    }

    public record RunIngredient(UUID productId, String productName, String productItemCode, BigDecimal quantityUsed, BigDecimal cost) {
    }

    public record RunDetail(RunSummary summary, BigDecimal ingredientCost, BigDecimal labourCost, BigDecimal extraCost,
                            String notes, List<RunIngredient> ingredients) {
    }
}
