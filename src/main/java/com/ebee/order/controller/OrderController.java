package com.ebee.order.controller;

import com.ebee.common.repeat.BookOnce;
import com.ebee.common.response.ApiResponse;
import com.ebee.common.response.PageResponse;
import com.ebee.common.util.PaginationUtils;
import com.ebee.common.util.SortableFields;
import com.ebee.order.dto.OrderLocationResponse;
import com.ebee.order.dto.OrderPreviewRequest;
import com.ebee.order.dto.OrderPreviewResponse;
import com.ebee.order.dto.OrderRequest;
import com.ebee.order.dto.OrderResponse;
import com.ebee.order.dto.OrderSettlementRequest;
import com.ebee.order.dto.PaymentResponse;
import com.ebee.order.dto.RecordPaymentRequest;
import com.ebee.order.dto.ReturnOrderItemRequest;
import com.ebee.order.dto.UseAdvanceRequest;
import com.ebee.order.enums.OrderStatus;
import com.ebee.order.enums.PaymentStatus;
import com.ebee.order.service.OrderLocationService;
import com.ebee.order.service.OrderService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import com.ebee.common.util.SortUtils;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final com.ebee.order.service.OrderDiscountService orderDiscountService;
    private final OrderLocationService orderLocationService;
    private final com.ebee.order.service.ChequeBounceService chequeBounceService;

    @BookOnce
    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<OrderResponse>> createOrder(@Valid @RequestBody OrderRequest request) {
        OrderResponse response = orderService.createOrder(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Order created successfully", response));
    }

    @GetMapping("/{id}/location")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderLocationResponse>> location(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Location retrieved", orderLocationService.of(id)));
    }

    @PostMapping("/preview")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<OrderPreviewResponse>> previewOrder(@Valid @RequestBody OrderPreviewRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Order priced", orderService.previewOrder(request)));
    }

    @GetMapping("/my")
    @PreAuthorize("hasRole('AGENT')")
    public ResponseEntity<ApiResponse<List<OrderResponse>>> getMyOrders() {
        List<OrderResponse> response = orderService.getMyOrders();
        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @GetMapping("/my/paginated")
    @PreAuthorize("hasRole('AGENT')")
    public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getMyOrdersPaginated(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        Pageable pageable = PageRequest.of(
                PaginationUtils.safePage(page),
                PaginationUtils.safeSize(size),
                SortUtils.parse(sort, SortableFields.AllowedFor.ORDER));
        PageResponse<OrderResponse> response = PageResponse.from(orderService.getMyOrdersPaginated(status, from, search, pageable));
        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<OrderResponse>> getOrderById(@PathVariable UUID id) {
        OrderResponse response = orderService.getOrderById(id);
        return ResponseEntity.ok(ApiResponse.success("Order retrieved successfully", response));
    }

    @GetMapping("/number/{orderNumber}")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<OrderResponse>> getOrderByOrderNumber(@PathVariable String orderNumber) {
        OrderResponse response = orderService.getOrderByOrderNumber(orderNumber);
        return ResponseEntity.ok(ApiResponse.success("Order retrieved successfully", response));
    }

    @GetMapping("/agent/{agentId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<List<OrderResponse>>> getOrdersByAgentId(@PathVariable UUID agentId) {
        List<OrderResponse> response = orderService.getOrdersByAgentId(agentId);
        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @GetMapping("/customer/{customerId}")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<List<OrderResponse>>> getOrdersByCustomerId(
            @PathVariable UUID customerId,
            @RequestParam(required = false) List<PaymentStatus> paymentStatus) {
        List<OrderResponse> response = orderService.getOrdersByCustomerId(customerId, paymentStatus);
        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @GetMapping("/customer/{customerId}/paginated")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getCustomerOrdersPaginated(
            @PathVariable UUID customerId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search) {
        Pageable pageable = PageRequest.of(
                PaginationUtils.safePage(page),
                PaginationUtils.safeSize(size),
                SortUtils.parse(sort, SortableFields.AllowedFor.ORDER));
        Page<OrderResponse> ordersPage = orderService.getCustomerOrdersPaginated(customerId, status, search, pageable);
        PageResponse<OrderResponse> response = PageResponse.from(ordersPage);
        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @GetMapping("/unassigned")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getUnassignedOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort) {
        Pageable pageable = PageRequest.of(
                PaginationUtils.safePage(page),
                PaginationUtils.safeSize(size),
                SortUtils.parse(sort, SortableFields.AllowedFor.ORDER));
        PageResponse<OrderResponse> response = orderService.getUnassignedOrdersPaginated(pageable);
        return ResponseEntity.ok(ApiResponse.success("Unassigned orders retrieved successfully", response));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<PageResponse<OrderResponse>>> getAllOrders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt,desc") String sort,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) String search,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {

        Pageable pageable = PageRequest.of(
                PaginationUtils.safePage(page),
                PaginationUtils.safeSize(size),
                SortUtils.parse(sort, SortableFields.AllowedFor.ORDER));

        Page<OrderResponse> ordersPage = from != null || (search != null && !search.isBlank())
                ? orderService.searchOrders(status, from, search, pageable)
                : status != null
                ? orderService.getOrdersByStatusPaginated(status, pageable)
                : orderService.getAllOrdersPaginated(pageable);

        PageResponse<OrderResponse> response = PageResponse.from(ordersPage);

        return ResponseEntity.ok(ApiResponse.success("Orders retrieved successfully", response));
    }

    @PatchMapping("/{id}/status")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> updateOrderStatus(
            @PathVariable UUID id,
            @RequestParam OrderStatus status) {
        OrderResponse response = orderService.updateOrderStatus(id, status);
        return ResponseEntity.ok(ApiResponse.success("Order status updated successfully", response));
    }

    @PatchMapping("/{id}/cancel")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> cancelOrder(
            @PathVariable UUID id,
            @Valid @RequestBody OrderSettlementRequest request) {
        OrderResponse response = orderService.cancelOrder(id, request);
        return ResponseEntity.ok(ApiResponse.success("Order cancelled successfully", response));
    }

    @PostMapping("/{id}/return")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> returnOrder(
            @PathVariable UUID id,
            @Valid @RequestBody ReturnOrderItemRequest request) {
        OrderResponse response = orderService.returnOrder(id, request);
        return ResponseEntity.ok(ApiResponse.success("Order returned successfully", response));
    }

    @BookOnce
    @PostMapping("/{id}/payment")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<OrderResponse>> recordPayment(
            @PathVariable UUID id,
            @Valid @RequestBody RecordPaymentRequest request) {
        OrderResponse response = orderService.recordPayment(id, request);
        return ResponseEntity.ok(ApiResponse.success("Payment recorded successfully", response));
    }

    /** The office only: a flat discount on the bill, booked as an expense. */
    @PostMapping("/{id}/discount")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> giveDiscount(
            @PathVariable UUID id,
            @Valid @RequestBody com.ebee.order.dto.GiveDiscountRequest request) {
        OrderResponse response = orderDiscountService.giveDiscount(id, request);
        return ResponseEntity.ok(ApiResponse.success("Discount given", response));
    }

    @GetMapping("/{id}/discounts")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<List<com.ebee.expense.dto.ExpenseResponse>>> getDiscounts(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Discounts retrieved", orderDiscountService.activeDiscounts(id)));
    }

    /** The office only: takes a bill discount back, so the customer owes it again. */
    @PostMapping("/{id}/discounts/{discountId}/undo")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> undoDiscount(
            @PathVariable UUID id, @PathVariable UUID discountId,
            @Valid @RequestBody com.ebee.order.dto.UndoDiscountRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Discount undone",
                orderDiscountService.undoDiscount(id, discountId, request.reason())));
    }

    /** The office only: what recording this cheque as bounced will do. */
    @GetMapping("/{id}/payments/{paymentId}/bounce")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<com.ebee.order.dto.BounceChequePreview>> previewBounce(
            @PathVariable UUID id, @PathVariable UUID paymentId) {
        return ResponseEntity.ok(ApiResponse.success("Cheque retrieved", chequeBounceService.preview(id, paymentId)));
    }

    /** The office only: the bank sent the cheque back, so the customer owes it again. */
    @PostMapping("/{id}/payments/{paymentId}/bounce")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> bounceCheque(
            @PathVariable UUID id, @PathVariable UUID paymentId,
            @Valid @RequestBody com.ebee.order.dto.BounceChequeRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Cheque recorded as bounced",
                chequeBounceService.bounce(id, paymentId, request)));
    }

    @GetMapping("/{id}/payments")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<ApiResponse<List<PaymentResponse>>> getPaymentHistory(@PathVariable UUID id) {
        List<PaymentResponse> response = orderService.getPaymentHistory(id);
        return ResponseEntity.ok(ApiResponse.success("Payment history retrieved successfully", response));
    }

    @PostMapping("/{id}/use-advance")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<OrderResponse>> useAdvance(
            @PathVariable UUID id,
            @Valid @RequestBody UseAdvanceRequest request) {
        OrderResponse response = orderService.useAdvance(id, request);
        return ResponseEntity.ok(ApiResponse.success("Advance applied successfully", response));
    }

    @GetMapping("/{id}/invoice")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<Resource> downloadInvoice(@PathVariable UUID id) {
        byte[] pdf = orderService.generateInvoicePdf(id);
        ByteArrayResource resource = new ByteArrayResource(pdf);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=invoice-" + id + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(resource);
    }

    @GetMapping("/{id}/receipt")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<Resource> downloadReceipt(@PathVariable UUID id) {
        byte[] pdf = orderService.generateReceiptPdf(id);
        ByteArrayResource resource = new ByteArrayResource(pdf);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=receipt-" + id + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(resource);
    }

    @GetMapping("/{id}/shipping-label")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    public ResponseEntity<Resource> downloadShippingLabel(@PathVariable UUID id) {
        byte[] pdf = orderService.generateShippingLabelPdf(id);
        ByteArrayResource resource = new ByteArrayResource(pdf);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=shipping-label-" + id + ".pdf")
                .contentType(MediaType.APPLICATION_PDF)
                .body(resource);
    }
}
