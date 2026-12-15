package com.ebee.shop.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** What a customer may see: their own details and orders, never costs, balances or staff notes. */
public final class ShopResponses {

    /** name, district and address are null until the first order. */
    public record Me(String phone, String name, String district, String address, boolean located) {
    }

    public record Item(UUID productId, String name, BigDecimal quantity, BigDecimal unitPrice, BigDecimal subtotal) {
    }

    public record ShopOrder(UUID id, String orderNumber, String status, String deliveryStatus,
                            BigDecimal totalAmount, BigDecimal deliveryFee, BigDecimal voucherDiscount,
                            LocalDateTime createdAt, List<Item> items) {
    }

    private ShopResponses() {
    }
}
