package com.ebee.trip.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.driver.entity.Driver;
import com.ebee.notification.DriverNotifier;
import com.ebee.trip.entity.Trip;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** What a driver is told when the office changes their trips. */
@Component
public class TripNotices {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US);

    private final DriverNotifier notifier;

    public TripNotices(DriverNotifier notifier) {
        this.notifier = notifier;
    }

    public void assigned(Trip trip) {
        send(trip.getDriver(), trip, AlertType.TRIP_ASSIGNED, "New trip",
                trip.getName() + " starts on " + DAY.format(trip.getStartDate()) + ".");
    }

    public void takenAway(Trip trip, Driver previous) {
        send(previous, trip, AlertType.TRIP_UPDATED, "Trip reassigned",
                trip.getName() + " has been given to someone else.");
    }

    public void ordersChanged(Trip trip, int added, int removed) {
        if (added == 0 && removed == 0) {
            return;
        }
        String change = removed == 0 ? count(added) + " added to " + trip.getName()
                : added == 0 ? count(removed) + " removed from " + trip.getName()
                : count(added) + " added and " + removed + " removed on " + trip.getName();
        send(trip.getDriver(), trip, AlertType.TRIP_UPDATED, "Trip updated", change + ".");
    }

    public void cancelled(Trip trip) {
        send(trip.getDriver(), trip, AlertType.TRIP_CANCELLED, "Trip cancelled",
                trip.getName() + " has been cancelled.");
    }

    private static String count(int orders) {
        return orders == 1 ? "1 order" : orders + " orders";
    }

    private void send(Driver driver, Trip trip, AlertType type, String title, String message) {
        if (driver == null) {
            return;
        }
        notifier.notify(driver.getUser(), driver.getFcmToken(), type, title, message, trip.getId(), "TRIP");
    }
}
