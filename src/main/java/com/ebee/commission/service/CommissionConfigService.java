package com.ebee.commission.service;

import com.ebee.commission.dto.CommissionConfigRequest;
import com.ebee.commission.dto.CommissionConfigResponse;
import com.ebee.commission.entity.CommissionConfig;
import com.ebee.commission.enums.CommissionType;
import com.ebee.commission.mapper.CommissionMapper;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.repository.CommissionConfigRepository;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.accounting.service.LedgerService;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CommissionConfigService {

    private final CommissionConfigRepository configRepository;
    private final CommissionRepository commissionRepository;
    private final CommissionMapper mapper;
    private final LedgerService ledgerService;
    private final SecurityService securityService;
    private final AuditLogService auditLogService;

    @Transactional
    public CommissionConfigResponse createConfig(CommissionConfigRequest request) {
        CommissionRates.require(request.getCommissionRate());
        request.setHoldDays(null); // set through the default config, by a super admin
        if (request.getType() == CommissionType.DEFAULT &&
            configRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT).isPresent()) {
            throw new IllegalStateException("A default commission config already exists. Use PUT /api/commission-configs/default to update it.");
        }
        CommissionConfig config = mapper.toConfigEntity(request);
        config = configRepository.save(config);
        return mapper.toConfigResponse(config);
    }

    @Transactional
    public CommissionConfigResponse updateConfig(UUID id, CommissionConfigRequest request) {
        if (request.getCommissionRate() != null) {
            CommissionRates.require(request.getCommissionRate());
        }
        request.setHoldDays(null); // set through the default config, by a super admin
        CommissionConfig config = getConfigEntity(id);
        BigDecimal previousRate = config.getCommissionRate();
        mapper.updateConfigFromRequest(request, config);
        config = configRepository.save(config);
        if (config.getType() == CommissionType.DEFAULT && rateChanged(previousRate, request.getCommissionRate())) {
            recalculateLinkedCommissions(config);
        }
        return mapper.toConfigResponse(config);
    }

    @Transactional
    public void deleteConfig(UUID id) {
        CommissionConfig config = getConfigEntity(id);
        config.setIsActive(false);
        configRepository.save(config);
    }

    public CommissionConfigResponse getConfigById(UUID id) {
        return mapper.toConfigResponse(getConfigEntity(id));
    }

    public List<CommissionConfigResponse> getAllConfigs() {
        return configRepository.findAll().stream()
                .map(mapper::toConfigResponse)
                .toList();
    }

    public List<CommissionConfigResponse> getActiveConfigs() {
        return configRepository.findByIsActiveTrue().stream()
                .map(mapper::toConfigResponse)
                .toList();
    }

    public List<CommissionConfigResponse> getConfigsByType(CommissionType type) {
        return configRepository.findByType(type).stream()
                .map(mapper::toConfigResponse)
                .toList();
    }

    public List<CommissionConfigResponse> getActiveConfigsByType(CommissionType type) {
        return configRepository.findByIsActiveTrueAndType(type).stream()
                .map(mapper::toConfigResponse)
                .toList();
    }

    public CommissionConfigResponse getDefaultConfig() {
        CommissionConfig config = configRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT)
                .orElseThrow(() -> new ResourceNotFoundException("No active default commission config found"));
        return mapper.toConfigResponse(config);
    }

    @Transactional
    public CommissionConfigResponse updateDefaultConfig(CommissionConfigRequest request) {
        if (request.getCommissionRate() != null) {
            CommissionRates.require(request.getCommissionRate());
        }
        if (request.getHoldDays() != null) {
            CommissionHold.require(request.getHoldDays());
        }
        Optional<CommissionConfig> existing = configRepository.findFirstByTypeAndIsActiveTrue(CommissionType.DEFAULT);
        CommissionConfig config;
        if (existing.isPresent()) {
            config = existing.get();
            BigDecimal previousRate = config.getCommissionRate();
            Integer previousHold = config.getHoldDays();
            mapper.updateConfigFromRequest(request, config);
            config.setType(CommissionType.DEFAULT);
            if (config.getMinAmount() == null) config.setMinAmount(BigDecimal.ZERO);
            config = configRepository.save(config);
            if (request.getHoldDays() != null && !request.getHoldDays().equals(previousHold)) {
                auditLogService.record(AuditAction.UPDATE, "CommissionConfig", config.getId(),
                        "Commission hold after delivery: " + previousHold + " to " + request.getHoldDays() + " days");
            }
            if (rateChanged(previousRate, request.getCommissionRate())) {
                recalculateLinkedCommissions(config);
            }
        } else {
            config = mapper.toConfigEntity(request);
            config.setType(CommissionType.DEFAULT);
            // The settings page sends only the rate; on a new installation there is nothing to keep these from.
            if (config.getName() == null || config.getName().isBlank()) config.setName("Default commission");
            if (config.getAppliesTo() == null || config.getAppliesTo().isBlank()) config.setAppliesTo("ALL");
            if (config.getEffectiveFrom() == null) {
                config.setEffectiveFrom(LocalDateTime.now());
            }
            config.setIsActive(true);
            config = configRepository.save(config);
        }
        return mapper.toConfigResponse(config);
    }

    private boolean rateChanged(BigDecimal previousRate, BigDecimal newRate) {
        // No new rate given: the one it has is kept.
        if (newRate == null) {
            return false;
        }
        return previousRate == null || previousRate.compareTo(newRate) != 0;
    }

    private void recalculateLinkedCommissions(CommissionConfig config) {
        List<Commission> commissions = commissionRepository.findByConfigIdAndStatusIn(
                config.getId(), List.of(CommissionStatus.CALCULATED, CommissionStatus.APPROVED));

        BigDecimal newRate = config.getCommissionRate();
        for (Commission candidate : commissions) {
            // Locked and checked again: it may have been paid or cancelled since the list was read.
            Commission commission = commissionRepository.findByIdForUpdate(candidate.getId()).orElse(candidate);
            if (commission.getStatus() != CommissionStatus.CALCULATED
                    && commission.getStatus() != CommissionStatus.APPROVED) {
                continue;
            }
            BigDecimal amount = commission.getOrderAmount()
                    .multiply(newRate)
                    .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            // The agent ledger was credited with the old amount, so it takes the difference.
            BigDecimal change = amount.subtract(commission.getCommissionAmount());
            commission.setCommissionRate(newRate);
            commission.setCommissionAmount(amount);
            commissionRepository.save(commission);
            String label = "Commission rate changed to " + newRate.toPlainString() + "% for Order "
                    + commission.getOrder().getOrderNumber();
            if (change.signum() > 0) {
                ledgerService.recordAgentCommission(commission.getAgent().getId(), commission.getId(), change,
                        label, securityService.getCurrentUserId());
            } else if (change.signum() < 0) {
                ledgerService.recordAgentCommissionReversal(commission.getAgent().getId(), commission.getId(),
                        change.negate(), label + " (reversal)", securityService.getCurrentUserId());
            }
        }
    }

    private CommissionConfig getConfigEntity(UUID id) {
        return configRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Commission config not found: " + id));
    }
}
