package com.ebee.product.dto;

import java.math.BigDecimal;
import java.util.UUID;

/** How the shop's catalogue is narrowed and ordered. Anything left out means "any". */
public record ShopSearch(String search, String category, boolean offers, String brand,
                         BigDecimal minPrice, BigDecimal maxPrice, String sort, UUID banner) {

    /** Stands for "no banner": a null id would leave Postgres unable to type it. */
    public static final UUID ANY_BANNER = new UUID(0, 0);

    public ShopSearch {
        search = search == null ? "" : search.trim();
        category = category == null ? "" : category.trim();
        brand = brand == null ? "" : brand.trim();
        minPrice = minPrice == null ? BigDecimal.ZERO : minPrice;
        maxPrice = maxPrice == null ? BigDecimal.valueOf(1_000_000_000) : maxPrice;
        sort = sort == null ? "" : sort.trim();
        banner = banner == null ? ANY_BANNER : banner;
    }
}
