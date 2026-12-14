package com.ebee.order.dto;

import java.math.BigDecimal;
import java.util.List;

/** What an online cart would cost, delivered to one district. */
public record OnlineQuote(List<Line> lines, BigDecimal itemsTotal, BigDecimal voucherDiscount,
                          BigDecimal deliveryFee, BigDecimal total) {

    public record Line(String itemCode, BigDecimal unitPrice, BigDecimal subtotal) {
    }
}
