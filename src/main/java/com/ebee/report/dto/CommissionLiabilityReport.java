package com.ebee.report.dto;

import lombok.Builder;
import lombok.Data;

import java.math.BigDecimal;

@Data
@Builder
public class CommissionLiabilityReport {
    private BigDecimal totalUnpaid;
    private BigDecimal approvedAmount;
    private BigDecimal processingAmount;
    /** The part of processingAmount that is paid out: what agents owe us comes off first. */
    private BigDecimal readyToPay;
    private Long approvedCount;
    private Long processingCount;
    /** Agents with a commission ready to be paid. */
    private Long processingAgents;
}
