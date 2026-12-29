package com.ebee.finance.dto;

import com.ebee.common.response.PageResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** One page of an account statement. The balances are for the whole period, not just the page. */
public record AccountStatementPage(UUID accountId, String accountName, LocalDate from, LocalDate to,
                                   BigDecimal openingBalance, BigDecimal closingBalance,
                                   PageResponse<AccountStatement.Line> page) {
}
