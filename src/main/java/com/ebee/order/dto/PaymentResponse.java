package com.ebee.order.dto;

import com.ebee.common.json.PrivateFile;
import com.ebee.order.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

public record PaymentResponse(
        UUID id,
        BigDecimal amount,
        PaymentMethod paymentMethod,
        String chequeNumber,
        @PrivateFile("payment-proofs/") String proofFileUrl,
        String recordedByName,
        LocalDateTime createdAt,
        /** Set when the cheque came back. */
        java.time.LocalDate bouncedOn
) {}
