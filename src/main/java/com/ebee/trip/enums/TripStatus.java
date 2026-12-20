package com.ebee.trip.enums;

/**
 * PLANNED -> IN_PROGRESS -> ADMIN_COMPLETED -> DONE, or CANCELLED before DONE.
 * The office confirms a trip (ADMIN_COMPLETED); only then can the driver or the office close it (DONE).
 * DONE and CANCELLED are terminal.
 */
public enum TripStatus {
    PLANNED,
    IN_PROGRESS,
    ADMIN_COMPLETED,
    DONE,
    CANCELLED;

    public boolean isTerminal() {
        return this == DONE || this == CANCELLED;
    }
}
