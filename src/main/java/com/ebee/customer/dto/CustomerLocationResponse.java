package com.ebee.customer.dto;

import com.ebee.customer.entity.LocationSource;

import java.time.LocalDateTime;

/** The point saved on a customer's address. Staff only: never part of the customer, which agents also read. */
public record CustomerLocationResponse(Double latitude, Double longitude, Integer accuracy,
                                       LocationSource source, LocalDateTime locatedAt) {
}
