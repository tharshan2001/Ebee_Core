package com.ebee.checkout.entity;

import com.ebee.common.enums.District;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/** What delivering to one district costs and how long it takes. */
@Entity
@Table(name = "delivery_rates")
public class DeliveryRate {

    @Id
    @Enumerated(EnumType.STRING)
    @Column(length = 10)
    private District district;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal fee = BigDecimal.ZERO;

    @Column(name = "min_days")
    private Integer minDays;

    @Column(name = "max_days")
    private Integer maxDays;

    protected DeliveryRate() {
    }

    public DeliveryRate(District district) {
        this.district = district;
    }

    public void set(BigDecimal fee, Integer minDays, Integer maxDays) {
        this.fee = fee;
        this.minDays = minDays;
        this.maxDays = maxDays;
    }

    public District getDistrict() {
        return district;
    }

    public BigDecimal getFee() {
        return fee;
    }

    public Integer getMinDays() {
        return minDays;
    }

    public Integer getMaxDays() {
        return maxDays;
    }
}
