package com.ebee.customer.dto;

/** The figures above the customer list. */
public record CustomerCounts(long total, long withOrders, long withoutOrders) {
}
