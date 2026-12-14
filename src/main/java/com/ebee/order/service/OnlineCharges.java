package com.ebee.order.service;

import com.ebee.checkout.service.DeliveryRateService;
import com.ebee.checkout.service.VoucherService;
import com.ebee.common.enums.District;
import com.ebee.order.entity.Order;
import com.ebee.order.entity.OrderItem;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * What only an online order has: a voucher off the goods and a delivery fee on top.
 * The voucher is shared over the lines, so each unit price is what was really paid for it and
 * returns, VAT and the ledger need to know nothing about vouchers.
 */
@Component
public class OnlineCharges {

    private final DeliveryRateService rates;
    private final VoucherService vouchers;

    public OnlineCharges(DeliveryRateService rates, VoucherService vouchers) {
        this.rates = rates;
        this.vouchers = vouchers;
    }

    /** Changes the order's priced lines and sets its fee, voucher and totals. */
    void apply(Order order, District district, String voucherCode, String phone, boolean redeem) {
        BigDecimal goods = total(order);
        BigDecimal discount = BigDecimal.ZERO;
        if (voucherCode != null && !voucherCode.isBlank()) {
            VoucherService.Applied applied = vouchers.apply(voucherCode, goods, phone, redeem);
            if (goods.signum() > 0) {
                // The share of each price that is still paid; rounding down favours the customer.
                BigDecimal kept = goods.subtract(applied.discount()).divide(goods, 10, RoundingMode.HALF_UP);
                order.getItems().forEach(item -> scale(item, kept));
            }
            discount = goods.subtract(total(order));
            order.setVoucherCode(applied.code());
        }
        BigDecimal fee = rates.rateFor(district).fee();
        order.setVoucherDiscount(discount);
        order.setDeliveryFee(fee);
        order.setTotalAmount(total(order).add(fee));
        order.setTaxTotal(order.getItems().stream()
                .map(item -> item.getTaxAmount() == null ? BigDecimal.ZERO : item.getTaxAmount())
                .reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    private static BigDecimal total(Order order) {
        return order.getItems().stream().map(OrderItem::getSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static void scale(OrderItem item, BigDecimal kept) {
        BigDecimal unitPrice = item.getUnitPrice().multiply(kept).setScale(2, RoundingMode.DOWN);
        item.setUnitPrice(unitPrice);
        item.setSubtotal(unitPrice.multiply(item.getQuantity()).setScale(2, RoundingMode.HALF_UP));
        if (item.getUnitTax() != null && item.getUnitTax().signum() > 0) {
            BigDecimal unitTax = item.getUnitTax().multiply(kept).setScale(item.getUnitTax().scale(), RoundingMode.HALF_UP);
            item.setUnitTax(unitTax);
            item.setTaxAmount(unitTax.multiply(item.getQuantity()).setScale(2, RoundingMode.HALF_UP));
        }
    }
}
