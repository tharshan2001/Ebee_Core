package com.ebee.inventory.dto;

import com.ebee.common.response.PageResponse;

/** One page of expiring batches; {@code expired} counts every batch already past its date, not just the page. */
public record ExpiringStockPage(PageResponse<ExpiringStockResponse> page, long expired) {
}
