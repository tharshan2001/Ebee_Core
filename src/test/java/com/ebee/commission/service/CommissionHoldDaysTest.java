package com.ebee.commission.service;

import com.ebee.agent.entity.Agent;
import com.ebee.commission.dto.CommissionConfigRequest;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.entity.CommissionConfig;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.enums.CommissionType;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The days a commission is held after delivery, set by a super admin. */
@Transactional
class CommissionHoldDaysTest extends RealDatabaseTest {

    @Autowired private CommissionConfigService configs;
    @Autowired private CommissionLifecycleService lifecycle;
    @Autowired private CommissionRepository commissions;
    @Autowired private CommissionHold hold;

    private CommissionConfig config;

    @BeforeEach
    void setUpDefault() {
        ensureDefaultCommissionRate();
        config = commissionConfigRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT).orElseThrow();
    }

    private void setHold(int days) {
        CommissionConfigRequest request = new CommissionConfigRequest();
        request.setHoldDays(days);
        configs.updateDefaultConfig(request);
    }

    private Commission deliveredDaysAgo(int days) {
        Agent agent = agent();
        return commissions.save(Commission.builder().agent(agent).order(order(agent, customer(), "1000.00"))
                .orderAmount(new BigDecimal("1000.00")).commissionRate(new BigDecimal("7.5"))
                .commissionAmount(new BigDecimal("75.00")).status(CommissionStatus.APPROVED)
                .calculatedAt(LocalDateTime.now().minusDays(days)).approvedAt(LocalDateTime.now().minusDays(days)).build());
    }

    private CommissionStatus statusOf(Commission c) {
        return commissions.findById(c.getId()).orElseThrow().getStatus();
    }

    @Test
    void theNightlyRunReleasesByTheSetNumberOfDays() {
        Commission fiveDays = deliveredDaysAgo(5);
        setHold(7);
        lifecycle.processApprovedCommissions();
        assertThat(statusOf(fiveDays)).isEqualTo(CommissionStatus.APPROVED);

        setHold(5);
        lifecycle.processApprovedCommissions();
        assertThat(statusOf(fiveDays)).isEqualTo(CommissionStatus.PROCESSING);
    }

    @Test
    void releasingByHandFollowsItToo() {
        Commission twelveDays = deliveredDaysAgo(12);
        setHold(14);
        assertThatThrownBy(() -> lifecycle.markAsProcessing(twelveDays.getId())).hasMessageContaining("14-day");
        setHold(0);
        lifecycle.markAsProcessing(twelveDays.getId());
        assertThat(statusOf(twelveDays)).isEqualTo(CommissionStatus.PROCESSING);
    }

    @Test
    void theHoldAndTheRateAreChangedSeparately() {
        BigDecimal rate = config.getCommissionRate();
        setHold(21);
        assertThat(config.getCommissionRate()).isEqualByComparingTo(rate);

        CommissionConfigRequest request = new CommissionConfigRequest();
        request.setCommissionRate(new BigDecimal("9"));
        configs.updateDefaultConfig(request);
        assertThat(hold.days()).isEqualTo(21);
    }

    @Test
    void onlyTheSuperAdminEndpointChangesTheHold_withinZeroTo90() {
        int before = hold.days();
        CommissionConfigRequest request = new CommissionConfigRequest();
        request.setHoldDays(3);
        configs.updateConfig(config.getId(), request);
        assertThat(hold.days()).isEqualTo(before);

        assertThatThrownBy(() -> setHold(-1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> setHold(91)).isInstanceOf(IllegalArgumentException.class);
    }
}
