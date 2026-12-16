package com.ebee.report.dto;

import lombok.Builder;
import lombok.Data;

import java.time.LocalDate;

/** How many orders were placed on one day, and what status each of them is in now. */
@Data
@Builder
public class SalesStatusTrendReport {
    private LocalDate day;
    private String status;
    private Long count;
}
