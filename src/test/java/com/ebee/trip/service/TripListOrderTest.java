package com.ebee.trip.service;

import com.ebee.support.RealDatabaseTest;
import com.ebee.trip.entity.Trip;
import com.ebee.trip.enums.TripStatus;
import com.ebee.trip.repository.TripRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class TripListOrderTest extends RealDatabaseTest {

    @Autowired private TripRepository tripRepository;

    @Test
    void runningTripsComeEarliestStartFirstThenOldest() {
        LocalDate today = LocalDate.now();
        Trip today1 = running("today 1", today);
        Trip today2 = running("today 2", today);
        Trip yesterday = running("yesterday", today.minusDays(1));

        // An update moves the row in the table; it must not move it in the list.
        today1.setNotes("changed");
        tripRepository.saveAndFlush(today1);

        assertThat(tripRepository.search(TripStatus.IN_PROGRESS, null, null, null))
                .filteredOn(t -> t.getName().endsWith(suffix))
                .containsExactly(yesterday, today1, today2);
    }

    private Trip running(String name, LocalDate day) {
        return tripRepository.saveAndFlush(Trip.builder()
                .name(name + " " + suffix)
                .startDate(day)
                .endDate(day)
                .status(TripStatus.IN_PROGRESS)
                .build());
    }
}
