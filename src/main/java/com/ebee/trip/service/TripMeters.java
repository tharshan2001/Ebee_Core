package com.ebee.trip.service;

import com.ebee.trip.entity.Trip;

import java.math.BigDecimal;

/** Odometer rules shared by the driver app and the office. */
public final class TripMeters {

    private TripMeters() {
    }

    /** A meter reading must be given and cannot be negative. */
    public static BigDecimal reading(BigDecimal value, String label) {
        if (value == null) {
            throw new IllegalStateException(label + " reading is required");
        }
        if (value.signum() < 0) {
            throw new IllegalStateException(label + " reading cannot be negative");
        }
        return value.setScale(1, java.math.RoundingMode.HALF_UP); // as it is stored, so the mileage adds up
    }

    /** The mileage of a finished or cancelled trip is final. */
    public static void requireOpen(Trip trip) {
        if (trip.getStatus().isTerminal()) {
            throw new IllegalStateException("This trip is over. Its mileage can't be changed");
        }
    }

    /** Records the end meter and works the mileage out as end minus start. */
    public static void close(Trip trip, BigDecimal endMeterKm) {
        endMeterKm = reading(endMeterKm, "End meter");
        BigDecimal start = trip.getStartMeterKm();
        if (start != null) {
            if (endMeterKm.compareTo(start) < 0) {
                throw new IllegalStateException("End meter cannot be below the start meter (" + start.stripTrailingZeros().toPlainString() + ")");
            }
            trip.setMileageKm(endMeterKm.subtract(start));
        }
        trip.setEndMeterKm(endMeterKm);
    }
}
