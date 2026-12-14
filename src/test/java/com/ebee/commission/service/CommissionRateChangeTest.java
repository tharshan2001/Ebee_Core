package com.ebee.commission.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.commission.dto.CommissionConfigRequest;
import com.ebee.commission.entity.Commission;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class CommissionRateChangeTest extends RealDatabaseTest {

    @Autowired private CommissionCalculationService calculation;
    @Autowired private CommissionConfigService configs;
    @Autowired private LedgerService ledger;

    private void setDefaultRate(String rate) {
        CommissionConfigRequest request = new CommissionConfigRequest();
        request.setCommissionRate(new BigDecimal(rate));
        configs.updateDefaultConfig(request);
    }

    @Test
    void theAgentLedgerFollowsARateChange() {
        ensureDefaultCommissionRate();
        setDefaultRate("10");
        Agent agent = agent();
        Commission commission = calculation.calculateCommissionForOrder(order(agent, customer(), "1000.00"));
        assertThat(ledger.getAgentBalance(agent.getId())).isEqualByComparingTo("100.00");

        setDefaultRate("12");
        assertThat(commission.getCommissionAmount()).isEqualByComparingTo("120.00");
        assertThat(ledger.getAgentBalance(agent.getId())).isEqualByComparingTo("120.00");

        setDefaultRate("5");
        assertThat(ledger.getAgentBalance(agent.getId())).isEqualByComparingTo("50.00");
    }
}
