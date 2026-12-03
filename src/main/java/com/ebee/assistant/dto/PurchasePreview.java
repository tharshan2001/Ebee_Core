package com.ebee.assistant.dto;

import com.ebee.assistant.enums.ActionStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** Exactly what approving will create. {@code tax} is input VAT included in {@code total}. */
public record PurchasePreview(
        UUID id,
        ActionStatus status,
        String supplierName,
        String productName,
        BigDecimal quantity,
        BigDecimal unitPrice,
        BigDecimal tax,
        BigDecimal total,
        LocalDateTime expiresAt,
        UUID purchaseOrderId,
        String purchaseOrderNumber) {
}
