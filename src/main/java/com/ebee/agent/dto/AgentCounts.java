package com.ebee.agent.dto;

import java.math.BigDecimal;

/** The figures above the agent lists, over every agent. */
public record AgentCounts(long total, long active, long suspended, BigDecimal totalCommission) {
}
