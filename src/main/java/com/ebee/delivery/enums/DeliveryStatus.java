package com.ebee.delivery.enums;

public enum DeliveryStatus {
    PENDING("waiting"), ASSIGNED("on a trip"), PICKED_UP("picked up"), IN_TRANSIT("on the way"),
    DELIVERED("delivered"), FAILED("failed"), FAILED_PERMANENT("failed for good");

    private final String words;

    DeliveryStatus(String words) {
        this.words = words;
    }

    public String words() {
        return words;
    }

    /** Why a delivery that is {@code current} can't become this. */
    public String refusedFrom(DeliveryStatus current) {
        return "This delivery is " + current.words + ", so it can't be marked " + words;
    }
}
