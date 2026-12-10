package com.ebee.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;
import java.util.UUID;

/** What an unsaved order would cost. Fields mean the same as on {@link OrderRequest}. */
@Data
public class OrderPreviewRequest {

    private String agentCode;

    /** Optional: without a known customer, normal (not price group) prices are used. */
    private String customerPhoneNumber;

    private UUID locationId;

    @NotEmpty(message = "Order must contain at least one item")
    @Valid
    private List<OrderItemRequest> items;
}
