package com.ebee.assistant.service.live;

import com.ebee.assistant.dto.AssistantReply;
import com.ebee.trip.dto.TripResponse;
import com.ebee.trip.enums.TripStatus;
import com.ebee.trip.service.TripService;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class ActiveTripsAnswer implements LiveAnswer {

    private final TripService tripService;

    public ActiveTripsAnswer(TripService tripService) {
        this.tripService = tripService;
    }

    @Override
    public String id() {
        return "data-active-trips";
    }

    @Override
    public Result answer(String question) {
        List<TripResponse> trips = tripService.getAllTrips(TripStatus.IN_PROGRESS, null, null, null);
        if (trips.isEmpty()) {
            return Result.of("No trip is on the road right now.");
        }
        return new Result(Formats.count(trips.size(), "trip is", "trips are") + " on the road."
                + Formats.showing(trips),
                trips.stream().limit(Formats.MAX_ROWS).map(trip -> new AssistantReply.Row(
                        trip.getName(), trip.getDriverName(),
                        trip.getDeliveredOrderCount() + " of " + trip.getOrderCount() + " delivered",
                        "/trips/" + trip.getId())).toList());
    }
}
