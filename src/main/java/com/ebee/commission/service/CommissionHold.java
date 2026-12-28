package com.ebee.commission.service;

import com.ebee.commission.entity.CommissionConfig;
import com.ebee.commission.enums.CommissionType;
import com.ebee.commission.repository.CommissionConfigRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** How many days a commission is held after delivery, in case the order is returned, before it can be paid. */
@Component
@RequiredArgsConstructor
public class CommissionHold {

    public static final int DEFAULT_DAYS = 10;
    public static final int MAX_DAYS = 90;

    private final CommissionConfigRepository configRepository;

    public int days() {
        return configRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT)
                .map(CommissionConfig::getHoldDays)
                .orElse(DEFAULT_DAYS);
    }

    static void require(int days) {
        if (days < 0 || days > MAX_DAYS) {
            throw new IllegalArgumentException("Commissions can be held for 0 to " + MAX_DAYS + " days.");
        }
    }
}
