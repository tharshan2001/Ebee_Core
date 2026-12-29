package com.ebee.payout.service;

import com.ebee.agent.entity.Agent;
import com.ebee.agent.repository.AgentRepository;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.common.service.PrintTemplateService;
import com.ebee.payout.dto.PayoutResponse;
import com.ebee.payout.entity.Payout;
import com.ebee.payout.enums.PayoutStatus;
import com.ebee.payout.mapper.PayoutMapper;
import com.ebee.payout.repository.PayoutRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class PayoutService {

    private final PayoutRepository payoutRepository;
    private final CommissionRepository commissionRepository;
    private final AgentRepository agentRepository;
    private final PayoutMapper payoutMapper;
    private final PrintTemplateService printTemplateService;
    private final SecurityService securityService;
    private final com.ebee.audit.service.AuditLogService auditLogService;

    @Transactional(readOnly = true)
    public List<PayoutResponse> getAllPayouts() {
        List<Payout> payouts = payoutRepository.findAll();
        return payoutMapper.toResponseList(payouts);
    }

    /** Every statement, newest first, a page at a time. */
    @Transactional(readOnly = true)
    public org.springframework.data.domain.Page<PayoutResponse> getPayoutsPage(org.springframework.data.domain.Pageable pageable) {
        return payoutRepository.findAllByOrderByCreatedAtDescIdAsc(pageable).map(payoutMapper::toResponse);
    }

    @Transactional(readOnly = true)
    public PayoutResponse getPayoutById(UUID id) {
        Payout payout = payoutRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payout", "id", id));
        return payoutMapper.toResponse(payout);
    }

    @Transactional(readOnly = true)
    public List<PayoutResponse> getPayoutsByAgentId(UUID agentId) {
        List<Payout> payouts = payoutRepository.findByAgentIdOrderByCreatedAtDesc(agentId);
        return payoutMapper.toResponseList(payouts);
    }

    /** The signed-in agent's own statements, newest first. */
    @Transactional(readOnly = true)
    public List<PayoutResponse> getMyPayouts() {
        UUID userId = securityService.getCurrentUserId();
        Agent agent = agentRepository.findByUserId(userId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent", "userId", userId));
        return getPayoutsByAgentId(agent.getId());
    }

    @Transactional
    public List<PayoutResponse> createBatchPayouts(List<UUID> agentIds) {
        // Take the agents' locks first: a second batch for the same agents waits here, then sees
        // these commissions as already on a payout instead of putting them on another one.
        List<Agent> lockedAgents = agentRepository.findAllByIdForUpdate(agentIds);
        if (lockedAgents.size() != new java.util.HashSet<>(agentIds).size()) {
            List<UUID> found = lockedAgents.stream().map(Agent::getId).toList();
            throw new ResourceNotFoundException("Agent", "id",
                    agentIds.stream().filter(id -> !found.contains(id)).findFirst().orElse(null));
        }
        // Only PAID commissions not already on a payout — re-running a batch used to include every
        // paid commission again and produce duplicate payouts.
        List<Commission> paidCommissions = commissionRepository.findPaidNotInPayoutForAgents(agentIds);
        if (paidCommissions.isEmpty()) {
            throw new IllegalArgumentException("No paid commissions left to put on a payout for these agents");
        }

        Map<UUID, List<Commission>> commissionsByAgent = paidCommissions.stream()
                .collect(Collectors.groupingBy(c -> c.getAgent().getId()));

        List<Payout> payouts = new ArrayList<>();

        for (Map.Entry<UUID, List<Commission>> entry : commissionsByAgent.entrySet()) {
            UUID agentId = entry.getKey();
            List<Commission> commissions = entry.getValue();

            Agent agent = agentRepository.findById(agentId)
                    .orElseThrow(() -> new ResourceNotFoundException("Agent", "id", agentId));

            // Net cash actually paid (after any clawback recovered at payment time).
            BigDecimal totalAmount = commissions.stream()
                    .map(Commission::getNetPaidAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            List<UUID> commissionIds = commissions.stream()
                    .map(Commission::getId)
                    .toList();

            Payout payout = Payout.builder()
                    .agentId(agentId)
                    .agentName(agent.getUser().getFirstName() + " " + agent.getUser().getLastName())
                    .totalAmount(totalAmount)
                    .commissionIds(new ArrayList<>(commissionIds))
                    .status(PayoutStatus.PENDING)
                    .build();

            payouts.add(payoutRepository.save(payout));

            log.info("Created payout for agent {} amount {}", agentId, totalAmount);
        }

        return payoutMapper.toResponseList(payouts);
    }

    @Transactional
    public PayoutResponse processPayout(UUID id) {
        Payout payout = payoutRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payout", "id", id));

        if (payout.getStatus() == PayoutStatus.PROCESSED) {
            throw new IllegalStateException("Payout " + id + " is already processed");
        }

        // The cash left when each commission was paid; closing a statement must not claim otherwise.
        // One paid and then cancelled (its order came back) was still paid: the agent owes it back separately.
        long notPaid = commissionRepository.findAllById(payout.getCommissionIds()).stream()
                .filter(c -> c.getStatus() != com.ebee.commission.enums.CommissionStatus.PAID && c.getPaidAt() == null).count();
        if (notPaid > 0) {
            throw new IllegalStateException("Payout " + id + " includes " + notPaid
                    + " commission(s) that were never paid; it cannot be closed");
        }
        payout.setStatus(PayoutStatus.PROCESSED);
        payout.setPaidAt(LocalDateTime.now());
        payout = payoutRepository.save(payout);
        auditLogService.record(com.ebee.audit.enums.AuditAction.UPDATE, "Payout", id,
                "Payout statement for " + payout.getAgentName() + " closed: LKR " + payout.getTotalAmount());

        log.info("Payout {} processed", id);
        return payoutMapper.toResponse(payout);
    }

    @Transactional(readOnly = true)
    public byte[] getPayoutPdf(UUID id) {
        Payout payout = payoutRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Payout", "id", id));

        // Agents may only download their own payout statements.
        if (!securityService.isAdmin()) {
            UUID userId = securityService.getCurrentUserId();
            UUID ownAgentId = userId == null ? null
                    : agentRepository.findByUserId(userId).map(Agent::getId).orElse(null);
            if (ownAgentId == null || !ownAgentId.equals(payout.getAgentId())) {
                throw new AccessDeniedException("You can only download your own payout statements");
            }
        }

        log.info("PDF requested for payout {}", id);

        var variables = new java.util.LinkedHashMap<String, Object>();
        variables.put("payoutId", payout.getId().toString());
        variables.put("agentName", payout.getAgentName());
        variables.put("totalAmount", payout.getTotalAmount());
        variables.put("createdAt", payout.getCreatedAt());
        variables.put("status", payout.getStatus().name());
        // What the total is made of, so the agent can reconcile it.
        List<Map<String, Object>> lines = commissionRepository.findAllById(payout.getCommissionIds()).stream()
                .sorted(java.util.Comparator.comparing(Commission::getPaidAt,
                        java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder())))
                .map(c -> {
                    Map<String, Object> line = new java.util.LinkedHashMap<>();
                    line.put("orderNumber", c.getOrder() != null ? c.getOrder().getOrderNumber() : "-");
                    line.put("paidAt", c.getPaidAt());
                    line.put("amount", c.getNetPaidAmount());
                    return line;
                }).toList();
        variables.put("lines", lines);

        return printTemplateService.renderToPdf("payout-statement", variables);
    }
}
