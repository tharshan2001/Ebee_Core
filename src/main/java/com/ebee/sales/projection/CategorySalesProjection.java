package com.ebee.sales.projection;

import java.math.BigDecimal;

public interface CategorySalesProjection {
    String getCategory();
    java.math.BigDecimal getTotalQuantity();
    BigDecimal getTotalRevenue();
}
