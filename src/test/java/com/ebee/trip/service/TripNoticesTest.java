package com.ebee.trip.service;

import com.ebee.alert.enums.AlertType;
import com.ebee.driver.entity.Driver;
import com.ebee.notification.DriverNotifier;
import com.ebee.trip.entity.Trip;
import com.ebee.user.entity.User;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.UUID;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TripNoticesTest {

    @Test
    void theStartDayReadsAsADate() {
        DriverNotifier notifier = mock(DriverNotifier.class);
        User user = new User();
        Driver driver = Driver.builder().user(user).fcmToken("token").build();
        Trip trip = Trip.builder().id(UUID.randomUUID()).name("Colombo").driver(driver)
                .startDate(LocalDate.of(2026, 12, 1)).build();

        new TripNotices(notifier).assigned(trip);

        verify(notifier).notify(user, "token", AlertType.TRIP_ASSIGNED, "New trip",
                "Colombo starts on Dec 1.", trip.getId(), "TRIP");
    }
}
