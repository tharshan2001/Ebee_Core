package com.ebee.report.dto;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class CustomerSummaryReport {
    private Long totalCustomers;
    private Long newCustomersThisPeriod;
    /** Customers who ordered in the period. */
    private Long activeCustomers;
    /** Customers who ordered more than once in the period. */
    private Long repeatOrderCount;
    private Double repeatRate;
    private PeriodRange period;
}
