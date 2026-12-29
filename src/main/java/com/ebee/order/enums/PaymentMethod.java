package com.ebee.order.enums;

public enum PaymentMethod {
    CASH("Cash"),
    COD("Cash on delivery"),
    BANK_TRANSFER("Bank transfer"),
    CREDIT("Credit"),
    CARD_PAYMENT("Card"),
    CHEQUE("Cheque"),
    /** Not money: a flat discount the office gave on the bill. */
    DISCOUNT("Discount");

    private final String words;

    PaymentMethod(String words) {
        this.words = words;
    }

    /** As printed for the customer. */
    public String words() {
        return words;
    }
}
