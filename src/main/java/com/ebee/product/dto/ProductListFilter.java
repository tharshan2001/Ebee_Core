package com.ebee.product.dto;

import java.util.Set;

/**
 * What the product list is narrowed to. Empty means any. {@code stock} is "in", "low" or "out";
 * {@code active} is "true" or "false".
 */
public record ProductListFilter(String search, String category, String stock, String active) {

    public ProductListFilter {
        search = clean(search);
        category = clean(category);
        stock = oneOf("stock", clean(stock), Set.of("in", "low", "out"));
        active = oneOf("active", clean(active), Set.of("true", "false"));
    }

    private static String clean(String value) {
        return value == null || value.isBlank() || value.trim().equals("all") ? "" : value.trim();
    }

    private static String oneOf(String name, String value, Set<String> allowed) {
        if (!value.isEmpty() && !allowed.contains(value)) {
            throw new IllegalArgumentException("Invalid " + name + " filter '" + value + "'. Allowed: " + allowed);
        }
        return value;
    }
}
