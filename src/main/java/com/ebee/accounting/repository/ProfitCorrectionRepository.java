package com.ebee.accounting.repository;

import com.ebee.accounting.entity.ProfitCorrection;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface ProfitCorrectionRepository extends JpaRepository<ProfitCorrection, UUID> {

    List<ProfitCorrection> findByReferenceId(UUID referenceId);
}
