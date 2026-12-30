package com.ebee.order.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * @param lines     one per requested item, in request order
 * @param shortages products the whole order needs more of than the ship-from location has
 */
public record OrderPreviewResponse(List<Line> lines, BigDecimal total, BigDecimal taxTotal, List<Shortage> shortages) {

    /** {@code productUnitPrice} is after the product's own discount, before any extra one given on this order. */
    public record Line(BigDecimal unitPrice, BigDecimal listUnitPrice, BigDecimal productUnitPrice, BigDecimal subtotal) {}

    /** Quantities are in stock units. */
    public record Shortage(String productName, BigDecimal requested, BigDecimal available) {}
}
