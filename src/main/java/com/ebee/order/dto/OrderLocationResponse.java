package com.ebee.order.dto;

import com.ebee.customer.entity.LocationSource;

import java.time.LocalDateTime;

/** Staff only: never part of the order itself, which agents and customers also read. */
public record OrderLocationResponse(Double latitude, Double longitude, Integer accuracy,
                                    LocationSource source, LocalDateTime locatedAt,
                                    Double deliveredLatitude, Double deliveredLongitude, Integer deliveredAccuracy,
                                    boolean farFromPin) {
}
