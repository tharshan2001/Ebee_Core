package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.PurchaseDraft;
import com.ebee.assistant.dto.PurchasePreview;
import com.ebee.assistant.entity.AssistantPurchaseAction;
import com.ebee.assistant.enums.ActionStatus;
import com.ebee.assistant.repository.AssistantPurchaseActionRepository;
import com.ebee.assistant.service.action.PurchaseTerms;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.purchase.dto.PurchaseOrderItemRequest;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.PurchaseOrderResponse;
import com.ebee.purchase.service.PurchaseOrderService;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Prepare, then approve or reject, a purchase order. Approval creates the order only: nothing is received into
 * stock and nothing is paid. Only the person who prepared it can decide it, once, within the time limit.
 *
 * <p>Deliberately not one transaction: the claim commits first, so a second approval cannot start while the
 * order is being created, and the purchase service keeps its own transaction and number retry.
 */
@Service
public class PurchaseActionService {

    static final Duration TIME_LIMIT = Duration.ofMinutes(15);
    private static final String ENTITY = "AssistantPurchaseAction";

    private final AssistantPurchaseActionRepository repository;
    private final PurchaseTerms purchaseTerms;
    private final PurchaseOrderService purchaseOrderService;
    private final SecurityService securityService;
    private final AuditLogService auditLogService;
    private final AssistantProperties properties;
    private final Clock clock = Clock.systemDefaultZone();

    public PurchaseActionService(AssistantPurchaseActionRepository repository, PurchaseTerms purchaseTerms,
                                 PurchaseOrderService purchaseOrderService, SecurityService securityService,
                                 AuditLogService auditLogService, AssistantProperties properties) {
        this.repository = repository;
        this.purchaseTerms = purchaseTerms;
        this.purchaseOrderService = purchaseOrderService;
        this.securityService = securityService;
        this.auditLogService = auditLogService;
        this.properties = properties;
    }

    public PurchasePreview prepare(PurchaseDraft draft) {
        requireEnabled();
        PurchaseTerms.Terms terms = purchaseTerms.check(
                draft.supplierId(), draft.productId(), draft.quantity(), draft.unitPrice());
        LocalDateTime now = LocalDateTime.now(clock);
        AssistantPurchaseAction action = repository.save(new AssistantPurchaseAction(
                securityService.getCurrentUserId(), draft.supplierId(), draft.productId(), draft.quantity(),
                draft.unitPrice(), terms.total(), now, now.plus(TIME_LIMIT)));
        return preview(action, ActionStatus.PENDING, terms, null, null);
    }

    public PurchasePreview approve(UUID id) {
        requireEnabled();
        UUID userId = securityService.getCurrentUserId();
        claim(id, userId, ActionStatus.EXECUTING);
        AssistantPurchaseAction action = own(id, userId);
        PurchaseTerms.Terms terms;
        PurchaseOrderResponse order;
        try {
            terms = purchaseTerms.check(action.getSupplierId(), action.getProductId(),
                    action.getQuantity(), action.getUnitPrice());
            if (terms.total().compareTo(action.getTotal()) != 0) {
                throw new IllegalStateException("The total has changed since this was prepared. Prepare it again.");
            }
            order = purchaseOrderService.createOrder(request(action), userId);
        } catch (RuntimeException e) {
            // The purchase service rolled its own work back, so the action can safely wait again.
            repository.finish(id, ActionStatus.PENDING, null);
            throw e;
        }
        repository.finish(id, ActionStatus.EXECUTED, order.id());
        auditLogService.record(AuditAction.STATUS_CHANGE, ENTITY, id,
                "Approved purchase order " + order.poNumber() + " prepared with Mr. Buzz");
        return preview(action, ActionStatus.EXECUTED, terms, order.id(), order.poNumber());
    }

    public void reject(UUID id) {
        requireEnabled();
        claim(id, securityService.getCurrentUserId(), ActionStatus.REJECTED);
        auditLogService.record(AuditAction.STATUS_CHANGE, ENTITY, id, "Rejected a purchase prepared with Mr. Buzz");
    }

    private void claim(UUID id, UUID userId, ActionStatus to) {
        if (repository.claim(id, userId, to, LocalDateTime.now(clock)) == 1) {
            return;
        }
        AssistantPurchaseAction action = own(id, userId);
        throw new IllegalStateException(switch (action.getStatus()) {
            case PENDING -> "This preview has expired. Prepare it again.";
            case EXECUTING -> "This order is already being created. Check Purchase orders before trying again.";
            case EXECUTED -> "This order has already been created.";
            case REJECTED -> "This was rejected. Prepare it again.";
        });
    }

    /** Someone else's action looks the same as a missing one. */
    private AssistantPurchaseAction own(UUID id, UUID userId) {
        return repository.findById(id)
                .filter(action -> action.getRequestedBy().equals(userId))
                .orElseThrow(() -> new ResourceNotFoundException("That purchase preview was not found."));
    }

    /** Order only: no payment method, no paid amount and nothing received. */
    private static PurchaseOrderRequest request(AssistantPurchaseAction action) {
        return new PurchaseOrderRequest(action.getSupplierId(), "Prepared with Mr. Buzz",
                List.of(new PurchaseOrderItemRequest(action.getProductId(), action.getQuantity(),
                        action.getUnitPrice(), null)),
                null, null);
    }

    private static PurchasePreview preview(AssistantPurchaseAction action, ActionStatus status,
                                           PurchaseTerms.Terms terms, UUID orderId, String orderNumber) {
        return new PurchasePreview(action.getId(), status, terms.supplierName(), terms.productName(),
                action.getQuantity(), action.getUnitPrice(), terms.tax(), terms.total(), action.getExpiresAt(),
                orderId, orderNumber);
    }

    private void requireEnabled() {
        if (!properties.enabled()) {
            throw new IllegalStateException("Mr. Buzz is switched off.");
        }
    }
}
