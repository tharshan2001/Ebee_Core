package com.ebee.commission.service;

import com.ebee.commission.repository.CommissionRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.UUID;

/** The money agents would get if everything ready were paid now: what they owe us comes off first. */
@Component
public class ReadyToPay {

    private final CommissionRepository commissions;

    public ReadyToPay(CommissionRepository commissions) {
        this.commissions = commissions;
    }

    /** @param agents only these agents, or null for all */
    public BigDecimal amount(Collection<UUID> agents) {
        return commissions.readyToPayByAgent().stream()
                .filter(row -> agents == null || agents.contains((UUID) row[0]))
                .map(row -> ((BigDecimal) row[1]).subtract(row[2] != null ? (BigDecimal) row[2] : BigDecimal.ZERO).max(BigDecimal.ZERO))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
