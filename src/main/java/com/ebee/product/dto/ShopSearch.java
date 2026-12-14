package com.ebee.product.dto;

import java.math.BigDecimal;

/** How the shop's catalogue is narrowed and ordered. Anything left out means "any". */
public record ShopSearch(String search, String category, boolean offers, String brand,
                         BigDecimal minPrice, BigDecimal maxPrice, String sort) {

    public ShopSearch {
        search = search == null ? "" : search.trim();
        category = category == null ? "" : category.trim();
        brand = brand == null ? "" : brand.trim();
        minPrice = minPrice == null ? BigDecimal.ZERO : minPrice;
        maxPrice = maxPrice == null ? BigDecimal.valueOf(1_000_000_000) : maxPrice;
        sort = sort == null ? "" : sort.trim();
    }
}
