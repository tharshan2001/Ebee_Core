package com.ebee.product.dto;

import com.ebee.common.json.AdminOnly;
import com.ebee.inventory.dto.InventoryResponse;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
public class ProductResponse {

    private UUID id;
    private String name;
    private String itemCode;
    private String description;
    private String category;
    private BigDecimal price;
    @AdminOnly
    private BigDecimal costPrice;
    private Boolean isActive;
    private String discountType;
    private BigDecimal discountValue;
    private String maxDiscountType;
    private BigDecimal maxDiscountValue;
    private String brand;
    private java.util.UUID taxRateId;
    private Boolean tracksExpiry;
    /** The unit stock is counted in; names come from the units list. */
    private java.util.UUID unitId;
    /** SINGLE or VARIABLE (a header; its variations are the products sold). */
    private String productType;
    private String subCategory;
    private java.math.BigDecimal alertQuantity;
    private Integer shelfLifeDays;
    private java.math.BigDecimal weight;
    private Boolean notForSelling;
    private java.util.UUID parentProductId;
    private String variationName;
    private String tags;
    private List<ProductSpecification> specifications;
    private Boolean featured;
    private java.math.BigDecimal totalSold;
    private BigDecimal effectivePrice;
    private java.time.LocalDateTime discountStartsAt;
    private java.time.LocalDateTime discountEndsAt;
    private List<String> imageUrls;
    private List<ProductImageResponse> images;
    private InventoryResponse inventory;
    /** Whether any can be ordered. The only stock information anonymous visitors get. */
    private Boolean inStock;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
