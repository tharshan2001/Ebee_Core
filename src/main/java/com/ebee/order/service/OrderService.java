package com.ebee.order.service;

import com.ebee.common.response.PageResponse;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.PaymentResponse;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.dto.UseAdvanceRequest;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.ebee.order.dto.OrderPreviewRequest;
import com.ebee.order.dto.OrderPreviewResponse;
import java.util.List;
import java.util.UUID;

public interface OrderService {

    OrderResponse createOrder(OrderRequest request);

    /**
     * An order a customer places for themselves: no agent, so no commission, and no staff member
     * behind it. Payment is on delivery. The caller has already proved who the customer is.
     */
    OrderResponse createOnlineOrder(OrderRequest request, String voucherCode);

    /** Prices an online cart without saving anything. {@code phone} is null for a visitor. */
    com.ebee.order.dto.OnlineQuote quoteOnlineOrder(java.util.List<com.ebee.order.dto.OrderItemRequest> items,
            com.ebee.common.enums.District district, String voucherCode, String phone);

    /** Prices and stock for an order, worked out as {@link #createOrder} would, without saving anything. */
    OrderPreviewResponse previewOrder(OrderPreviewRequest request);

    OrderResponse getOrderById(UUID id);

    OrderResponse getOrderByOrderNumber(String orderNumber);

    List<OrderResponse> getOrdersByAgentId(UUID agentId);

    List<OrderResponse> getMyOrders();

    Page<OrderResponse> getMyOrdersPaginated(OrderStatus status, java.time.LocalDate from, String search, Pageable pageable);

    List<OrderResponse> getOrdersByCustomerId(UUID customerId);

    List<OrderResponse> getOrdersByCustomerId(UUID customerId, List<PaymentStatus> paymentStatuses);

    List<OrderResponse> getAllOrders();

    List<OrderResponse> getUnassignedOrders();

    List<OrderResponse> getUnassignedOrdersByStatus(OrderStatus status);

    List<OrderResponse> getUnassignedOrdersIncludingFailed();

    PageResponse<OrderResponse> getUnassignedOrdersPaginated(Pageable pageable);

    Page<OrderResponse> getAllOrdersPaginated(Pageable pageable);

    Page<OrderResponse> getOrdersByStatusPaginated(OrderStatus status, Pageable pageable);

    /** Orders matching every filter given: status, first day, and words to find. Each may be null. */
    Page<OrderResponse> searchOrders(OrderStatus status, java.time.LocalDate from, String search, Pageable pageable);

    Page<OrderResponse> getCustomerOrdersPaginated(UUID customerId, OrderStatus status, String search, Pageable pageable);

    OrderResponse updateOrderStatus(UUID id, OrderStatus status);

    OrderResponse cancelOrder(UUID id, OrderSettlementRequest request);

    OrderResponse returnOrder(UUID id, ReturnOrderItemRequest request);

    byte[] generateInvoicePdf(UUID id);

    byte[] generateReceiptPdf(UUID id);

    byte[] generateShippingLabelPdf(UUID id);

    OrderResponse recordPayment(UUID id, RecordPaymentRequest request);

    List<PaymentResponse> getPaymentHistory(UUID orderId);

    OrderResponse useAdvance(UUID orderId, UseAdvanceRequest request);
}
