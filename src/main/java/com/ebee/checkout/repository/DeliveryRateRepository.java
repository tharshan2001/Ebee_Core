package com.ebee.checkout.repository;

import com.ebee.checkout.entity.DeliveryRate;
import com.ebee.common.enums.District;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DeliveryRateRepository extends JpaRepository<DeliveryRate, District> {
}
