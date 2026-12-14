package com.ebee.checkout.service;

import com.ebee.checkout.dto.CheckoutDtos;
import com.ebee.checkout.entity.DeliveryRate;
import com.ebee.checkout.repository.DeliveryRateRepository;
import com.ebee.common.enums.District;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DeliveryRateService {

    private final DeliveryRateRepository rates;

    public DeliveryRateService(DeliveryRateRepository rates) {
        this.rates = rates;
    }

    /** Every district, with a free rate for those not set up. */
    @Transactional(readOnly = true)
    public List<CheckoutDtos.Rate> list() {
        Map<District, DeliveryRate> saved = rates.findAll().stream()
                .collect(Collectors.toMap(DeliveryRate::getDistrict, Function.identity()));
        return Arrays.stream(District.values())
                .map(d -> response(saved.getOrDefault(d, new DeliveryRate(d))))
                .toList();
    }

    @Transactional(readOnly = true)
    public CheckoutDtos.Rate rateFor(District district) {
        return response(rates.findById(district).orElseGet(() -> new DeliveryRate(district)));
    }

    @Transactional
    public CheckoutDtos.Rate update(District district, CheckoutDtos.RateUpdate update) {
        if (update.minDays() != null && update.maxDays() != null && update.minDays() > update.maxDays()) {
            throw new IllegalArgumentException("The fewest days cannot be more than the most days");
        }
        DeliveryRate rate = rates.findById(district).orElseGet(() -> new DeliveryRate(district));
        rate.set(update.fee(), update.minDays(), update.maxDays());
        return response(rates.save(rate));
    }

    private static CheckoutDtos.Rate response(DeliveryRate rate) {
        BigDecimal fee = rate.getFee().setScale(2, java.math.RoundingMode.HALF_UP);
        return new CheckoutDtos.Rate(rate.getDistrict().getDisplayName(), fee, rate.getMinDays(), rate.getMaxDays());
    }
}
