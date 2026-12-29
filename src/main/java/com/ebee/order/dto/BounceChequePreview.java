package com.ebee.order.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** What recording a cheque as bounced will do. */
public record BounceChequePreview(
        String chequeNumber,
        /** The whole cheque, also what it paid on other orders. */
        BigDecimal amount,
        String accountName,
        LocalDate receivedOn,
        List<String> otherOrders
) {}
