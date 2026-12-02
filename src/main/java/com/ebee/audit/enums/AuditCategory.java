package com.ebee.audit.enums;

import java.util.EnumSet;
import java.util.Set;

/** Groups audit rows for the Activity page filter chips. */
public enum AuditCategory {
    SECURITY(
            EnumSet.of(AuditAction.LOGIN, AuditAction.LOGOUT, AuditAction.PASSWORD_RESET,
                    AuditAction.PASSWORD_CHANGE, AuditAction.FORGOT_PASSWORD),
            Set.of("IpWhitelist", "BackupAuditLog")),
    ORDERS(
            EnumSet.of(AuditAction.DELIVERY_ASSIGN, AuditAction.DELIVERY_STATUS_CHANGE),
            Set.of("Order", "Trip", "ReturnExchangeRequest")),
    STOCK(
            EnumSet.noneOf(AuditAction.class),
            Set.of("Product", "ProductImage", "Combo", "Category", "Inventory", "InventoryLayer", "Stock",
                    "PurchaseOrder", "PurchaseOrderAttachment", "Supplier", "ImportJob")),
    MONEY(
            EnumSet.of(AuditAction.COMMISSION_APPROVE, AuditAction.COMMISSION_PROCESS, AuditAction.COMMISSION_PAY,
                    AuditAction.COMMISSION_CANCEL, AuditAction.COMMISSION_REJECT,
                    AuditAction.EXPENSE_APPROVE, AuditAction.EXPENSE_REJECT),
            Set.of("Commission", "CommissionConfig", "Expense", "Payment", "CustomerLedger", "SupplierLedger",
                    "AgentLedger", "AccountTransaction", "AccountingPeriod", "AccountingPeriodAudit",
                    "AccountingPeriodTransaction", "CustomerAdvanceTransaction")),
    PEOPLE(
            EnumSet.of(AuditAction.AGENT_APPROVE, AuditAction.AGENT_REJECT, AuditAction.AGENT_ACTIVATE,
                    AuditAction.AGENT_DEACTIVATE, AuditAction.DRIVER_CREATE, AuditAction.DRIVER_UPDATE,
                    AuditAction.DRIVER_AVAILABILITY_CHANGE),
            Set.of("User", "Agent", "AgentApplication", "Customer", "Driver"));

    private final Set<AuditAction> actions;
    private final Set<String> entityTypes;

    AuditCategory(Set<AuditAction> actions, Set<String> entityTypes) {
        this.actions = actions;
        this.entityTypes = entityTypes;
    }

    public Set<AuditAction> actions() {
        return actions;
    }

    public Set<String> entityTypes() {
        return entityTypes;
    }

    /** Sign-in actions belong to Security even though they are logged against a User. */
    public static Set<AuditAction> securityActions() {
        return SECURITY.actions;
    }

    public static AuditCategory parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return valueOf(raw.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown activity category: " + raw);
        }
    }
}
