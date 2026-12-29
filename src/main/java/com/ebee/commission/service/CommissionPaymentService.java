package com.ebee.commission.service;

import com.ebee.accounting.service.LedgerService;
import com.ebee.agent.entity.Agent;
import com.ebee.agent.repository.AgentRepository;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import com.ebee.commission.dto.BatchPaymentResponse;
import com.ebee.commission.dto.CommissionResponse;
import com.ebee.commission.entity.Commission;
import com.ebee.commission.enums.CommissionStatus;
import com.ebee.commission.mapper.CommissionMapper;
import com.ebee.commission.repository.CommissionRepository;
import com.ebee.common.exception.ResourceNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class CommissionPaymentService {

    private final CommissionRepository commissionRepository;
    private final CommissionMapper mapper;
    private final CommissionNotificationService commissionNotificationService;
    private final AuditLogService auditLogService;
    private final LedgerService ledgerService;
    private final SecurityService securityService;
    private final com.ebee.finance.service.MoneyAccountService moneyAccountService;
    private final AgentRepository agentRepository;
    private final CommissionHold hold;
    private final ReadyToPay readyToPay;

    @Transactional
    public CommissionResponse markAsPaid(UUID commissionId) {
        Commission commission = getCommissionEntity(commissionId);

        if (commission.getStatus() == CommissionStatus.PAID) {
            throw new IllegalStateException("Commission " + commissionId + " is already paid");
        }
        if (commission.getStatus() != CommissionStatus.PROCESSING) {
            throw new IllegalStateException(
                    "Commission " + commissionId + " must be in PROCESSING status to mark as paid (current: "
                    + commission.getStatus() + ")");
        }

        commission.setStatus(CommissionStatus.PAID);
        commission.setPaidAt(LocalDateTime.now());
        commission = commissionRepository.save(commission);

        auditLogService.record(AuditAction.COMMISSION_PAY, "Commission", commissionId,
                "Commission LKR " + commission.getCommissionAmount() + " for order "
                + commission.getOrder().getOrderNumber() + " paid");

        Agent agent = lockedAgent(commission);
        agent.setTotalCommission(agent.getTotalCommission().add(commission.getCommissionAmount()));
        agent.setTotalSales(agent.getTotalSales().add(commission.getOrderAmount()));
        settlePayout(commission, "Commission paid for Order " + commission.getOrder().getOrderNumber());
        commissionRepository.save(commission);

        commissionNotificationService.sendCommissionNotification(commission, "Paid",
                "It has been paid. Total earnings to date: LKR "
                + agent.getTotalCommission().setScale(2, RoundingMode.HALF_UP).toPlainString() + ".");

        return mapper.toResponse(commission);
    }

    /**
     * Pay a commission net of any clawback the agent still owes (D2). Only the cash actually paid
     * is debited to the agent ledger — the clawback was already debited when it arose.
     */
    private void settlePayout(Commission commission, String description) {
        Agent agent = commission.getAgent();
        BigDecimal recovered = commission.getCommissionAmount().min(agent.getClawbackBalance());
        BigDecimal cash = commission.getCommissionAmount().subtract(recovered);
        agent.setClawbackBalance(agent.getClawbackBalance().subtract(recovered));
        commission.setPaidAmount(cash);
        if (cash.signum() > 0) {
            // Without a payout account the cash book would silently miss this payment.
            if (moneyAccountService.defaultAccountName("COMMISSION_PAYOUT").isEmpty()) {
                throw new IllegalStateException(
                        "No active account is set for commission payouts. Set a default COMMISSION_PAYOUT account in Finance, then pay again.");
            }
            ledgerService.recordAgentPayout(agent.getId(), null, cash, description, securityService.getCurrentUserId());
            moneyAccountService.recordMovement(com.ebee.finance.entity.AccountTransaction.Direction.OUT, cash, "COMMISSION_PAYOUT", null,
                    com.ebee.finance.entity.AccountTransaction.Type.COMMISSION_PAYOUT, "COMMISSION", commission.getId(), description);
        }
        if (recovered.signum() > 0) {
            auditLogService.record(AuditAction.COMMISSION_PAY, "Commission", commission.getId(),
                    "Recovered LKR " + recovered + " of earlier clawbacks; paid LKR " + cash
                    + "; agent still owes LKR " + agent.getClawbackBalance());
        }
    }

    @Transactional
    public int processApprovedCommissions() {
        int holdDays = hold.days();
        LocalDateTime threshold = LocalDateTime.now().minusDays(holdDays);
        List<Commission> commissions = commissionRepository.findApprovedCommissionsOlderThan(threshold);
        commissions.sort(Comparator.comparing(Commission::getApprovedAt,
                Comparator.nullsLast(Comparator.naturalOrder())));
        int count = 0;
        // One transaction: a failure rolls the whole run back (it used to be logged per item while
        // the transaction was already doomed) and ScheduledJobMonitor alerts admins.
        // Notifications are best-effort inside NotificationService and can't fail the run.
        for (Commission candidate : commissions) {
            // Re-read under lock: it may have been rejected or cancelled since the list was loaded.
            Commission c = commissionRepository.findByIdForUpdate(candidate.getId()).orElse(null);
            if (c == null || c.getStatus() != CommissionStatus.APPROVED) {
                continue;
            }
            c.setStatus(CommissionStatus.PROCESSING);
            commissionRepository.save(c);
            commissionNotificationService.sendCommissionNotification(c, "Processing",
                    "It has been automatically moved to processing after the " + holdDays + "-day holding period.");
            count++;
        }
        return count;
    }

    @Transactional
    public BatchPaymentResponse payBatch(List<UUID> commissionIds) {
        BigDecimal totalPaid = BigDecimal.ZERO;
        int count = 0;
        List<CommissionResponse> paidList = new ArrayList<>();
        java.util.Set<UUID> agents = new java.util.HashSet<>();

        for (UUID id : commissionIds) {
            Commission c = getCommissionEntity(id);
            if (c.getStatus() != CommissionStatus.PROCESSING) {
                throw new IllegalStateException(
                        "Commission " + id + " for order " + c.getOrder().getOrderNumber()
                        + " is not in PROCESSING status (current: " + c.getStatus() + ")");
            }
            c.setStatus(CommissionStatus.PAID);
            c.setPaidAt(LocalDateTime.now());

            Agent agent = lockedAgent(c);
            agents.add(agent.getId());
            agent.setTotalCommission(agent.getTotalCommission() != null ? agent.getTotalCommission().add(c.getCommissionAmount()) : c.getCommissionAmount());
            agent.setTotalSales(agent.getTotalSales() != null ? agent.getTotalSales().add(c.getOrderAmount()) : c.getOrderAmount());

            settlePayout(c, "Commission paid (batch) for Order " + c.getOrder().getOrderNumber());

            commissionRepository.save(c);
            auditLogService.record(AuditAction.COMMISSION_PAY, "Commission", c.getId(),
                    "Commission LKR " + c.getCommissionAmount() + " for order "
                    + c.getOrder().getOrderNumber() + " paid via batch payment");
            commissionNotificationService.sendCommissionNotification(c, "Paid",
                    "It has been paid. Total earnings to date: LKR "
                    + agent.getTotalCommission().setScale(2, RoundingMode.HALF_UP).toPlainString() + ".");

            totalPaid = totalPaid.add(c.getNetPaidAmount());
            count++;
            paidList.add(mapper.toResponse(c));
        }

        BigDecimal remaining = readyToPay.amount(agents);

        return BatchPaymentResponse.builder()
                .totalPaid(totalPaid)
                .commissionsPaid(count)
                .remainingAvailable(remaining)
                .paidCommissions(paidList)
                .build();
    }

    private Agent lockedAgent(Commission commission) {
        return agentRepository.findByIdForUpdate(commission.getAgent().getId()).orElse(commission.getAgent());
    }

    private Commission getCommissionEntity(UUID id) {
        // Row-locked: pay and pay-batch check PROCESSING and then move money, so two requests must queue.
        return commissionRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Commission not found: " + id));
    }
}
