package com.ebee.tax.repository;

import com.ebee.tax.entity.TaxRate;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface TaxRateRepository extends JpaRepository<TaxRate, UUID> {
    List<TaxRate> findAllByOrderByRateDesc();
    boolean existsByNameIgnoreCase(String name);

    /** Active products sold at this rate. */
    @org.springframework.data.jpa.repository.Query("SELECT COUNT(p) FROM Product p WHERE p.taxRateId = :id AND p.isActive = true")
    long countProductsUsing(@org.springframework.data.repository.query.Param("id") UUID id);
}
