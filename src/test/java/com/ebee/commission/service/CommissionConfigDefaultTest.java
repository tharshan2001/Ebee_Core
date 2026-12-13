package com.ebee.commission.service;

import com.ebee.commission.dto.CommissionConfigRequest;
import com.ebee.commission.dto.CommissionConfigResponse;
import com.ebee.commission.enums.CommissionType;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class CommissionConfigDefaultTest extends RealDatabaseTest {

    @Autowired private CommissionConfigService service;

    @Test
    void theRateAloneIsEnoughForTheFirstDefault() {
        // As on a new installation: no default yet (rolled back after the test).
        commissionConfigRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT)
                .ifPresent(c -> c.setIsActive(false));
        commissionConfigRepository.flush();

        CommissionConfigRequest request = new CommissionConfigRequest();
        request.setCommissionRate(new BigDecimal("7"));

        CommissionConfigResponse saved = service.updateDefaultConfig(request);

        assertThat(saved.getCommissionRate()).isEqualByComparingTo("7");
        assertThat(saved.getAppliesTo()).isNotBlank();
    }
}
