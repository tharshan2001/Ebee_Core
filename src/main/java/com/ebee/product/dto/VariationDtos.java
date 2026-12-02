package com.ebee.product.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Request and response records for product variations and variation templates. */
public final class VariationDtos {

    private VariationDtos() {
    }

    /** One variation to add under a header. Price and cost default to the header's; the item code is generated when empty. */
    public record VariationInput(@NotBlank @Size(max = 100) String variationName,
                                 @DecimalMin("0") BigDecimal price,
                                 @DecimalMin("0") BigDecimal costPrice,
                                 @Size(max = 50) String itemCode) {
    }

    public record AddVariationsRequest(@NotEmpty @Size(max = 100) List<@Valid VariationInput> variations) {
    }

    public record TemplateRequest(@NotBlank @Size(max = 50) String name, @NotEmpty List<@NotBlank @Size(max = 50) String> values) {
    }

    public record TemplateResponse(UUID id, String name, List<String> values) {
    }
}
