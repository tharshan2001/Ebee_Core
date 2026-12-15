package com.ebee.common.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** A GPS reading. accuracy is the radius in metres the device claims, and may be unknown. */
public record GeoPoint(@NotNull @DecimalMin("-90") @DecimalMax("90") Double latitude,
                       @NotNull @DecimalMin("-180") @DecimalMax("180") Double longitude,
                       @PositiveOrZero Integer accuracy) {

    /** Readings rougher than this are kept for the record but never become an address's pin. */
    private static final int GOOD_ENOUGH_METRES = 100;

    /** A reading a device sent along with something more important: a bad one is dropped, not refused. */
    public static GeoPoint ifValid(Double latitude, Double longitude, Double accuracy) {
        if (latitude == null || longitude == null || !(Math.abs(latitude) <= 90) || !(Math.abs(longitude) <= 180)) {
            return null;
        }
        return new GeoPoint(latitude, longitude,
                accuracy != null && accuracy >= 0 && accuracy < 1_000_000 ? (int) Math.round(accuracy) : null);
    }

    public boolean precise() {
        return accuracy == null || accuracy <= GOOD_ENOUGH_METRES;
    }

    public static double metresBetween(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.pow(Math.sin(dLat / 2), 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.pow(Math.sin(dLng / 2), 2);
        return 2 * 6_371_000 * Math.asin(Math.sqrt(a));
    }
}
