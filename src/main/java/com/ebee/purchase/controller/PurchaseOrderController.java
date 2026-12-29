package com.ebee.purchase.controller;

import com.ebee.common.repeat.BookOnce;
import com.ebee.common.response.ApiResponse;
import com.ebee.common.response.PageResponse;
import com.ebee.common.security.SecurityService;
import com.ebee.common.util.SortableFields;
import com.ebee.purchase.dto.PurchaseOrderRequest;
import com.ebee.purchase.dto.PurchaseOrderResponse;
import com.ebee.purchase.dto.PurchaseOrderStatusRequest;
import com.ebee.purchase.dto.PurchaseOrderUpdateRequest;
import com.ebee.purchase.dto.ReceiveOrderRequest;
import com.ebee.purchase.dto.RecordPaymentRequest;
import com.ebee.purchase.dto.ReturnItemsRequest;
import com.ebee.purchase.service.PurchaseOrderService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/purchase-orders")
@PreAuthorize("hasRole('ADMIN')")
public class PurchaseOrderController {

    private final PurchaseOrderService purchaseOrderService;
    private final SecurityService securityService;

    public PurchaseOrderController(PurchaseOrderService purchaseOrderService,
                                   SecurityService securityService) {
        this.purchaseOrderService = purchaseOrderService;
        this.securityService = securityService;
    }

    @BookOnce
    @PostMapping
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> createOrder(@Valid @RequestBody PurchaseOrderRequest request) {
        UUID userId = securityService.getCurrentUserId();
        PurchaseOrderResponse response = purchaseOrderService.createOrder(request, userId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Purchase order created successfully", response));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> updateOrder(
            @PathVariable UUID id,
            @Valid @RequestBody PurchaseOrderUpdateRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.updateOrder(id, request);
        return ResponseEntity.ok(ApiResponse.success("Purchase order updated successfully", response));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> getOrder(@PathVariable UUID id) {
        PurchaseOrderResponse response = purchaseOrderService.getOrder(id);
        return ResponseEntity.ok(ApiResponse.success("Purchase order retrieved successfully", response));
    }

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<PurchaseOrderResponse>>> listOrders(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(defaultValue = "createdAt") String sortBy,
            @RequestParam(defaultValue = "desc") String sortDir) {
        String sortField = SortableFields.validateField(sortBy, SortableFields.PURCHASE_ORDER);
        Sort sort = sortDir.equalsIgnoreCase("asc") ? Sort.by(sortField).ascending() : Sort.by(sortField).descending();
        Pageable pageable = PageRequest.of(page, size, sort);
        Page<PurchaseOrderResponse> orders = purchaseOrderService.listOrders(search, pageable);
        return ResponseEntity.ok(ApiResponse.success("Purchase orders retrieved successfully", PageResponse.from(orders)));
    }

    @GetMapping("/by-supplier/{supplierId}")
    public ResponseEntity<ApiResponse<List<PurchaseOrderResponse>>> findBySupplier(@PathVariable UUID supplierId) {
        List<PurchaseOrderResponse> responses = purchaseOrderService.findBySupplier(supplierId);
        return ResponseEntity.ok(ApiResponse.success("Purchase orders retrieved successfully", responses));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody PurchaseOrderStatusRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.updateStatus(id, request);
        return ResponseEntity.ok(ApiResponse.success("Purchase order status updated successfully", response));
    }

    @PostMapping("/{id}/receive")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> receiveOrder(
            @PathVariable UUID id,
            @Valid @RequestBody ReceiveOrderRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.receiveOrder(id, request);
        return ResponseEntity.ok(ApiResponse.success("Purchase order received successfully", response));
    }

    @PostMapping("/{id}/close-short")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> closeShort(
            @PathVariable UUID id,
            @org.springframework.web.bind.annotation.RequestParam(required = false) String reason) {
        return ResponseEntity.ok(ApiResponse.success("Purchase order closed short",
                purchaseOrderService.closeShort(id, reason)));
    }

    @PostMapping("/{id}/return-items")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> returnItems(
            @PathVariable UUID id,
            @Valid @RequestBody ReturnItemsRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.returnItems(id, request);
        return ResponseEntity.ok(ApiResponse.success("Items returned successfully", response));
    }

    @BookOnce
    @PostMapping("/{id}/payments")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> recordPayment(
            @PathVariable UUID id,
            @Valid @RequestBody RecordPaymentRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.recordPayment(id, request);
        return ResponseEntity.ok(ApiResponse.success("Payment recorded successfully", response));
    }

    @BookOnce
    @PostMapping("/{id}/refunds")
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> recordRefund(
            @PathVariable UUID id,
            @Valid @RequestBody com.ebee.purchase.dto.RecordRefundRequest request) {
        PurchaseOrderResponse response = purchaseOrderService.recordRefund(id, request);
        return ResponseEntity.ok(ApiResponse.success("Supplier refund recorded successfully", response));
    }

    @PostMapping(value = "/{orderId}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<PurchaseOrderResponse>> addAttachment(
            @PathVariable UUID orderId,
            @RequestParam("file") MultipartFile file) {
        PurchaseOrderResponse response = purchaseOrderService.addAttachment(orderId, file);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Attachment added successfully", response));
    }

    @DeleteMapping("/{orderId}/attachments/{attachmentId}")
    public ResponseEntity<ApiResponse<Void>> deleteAttachment(
            @PathVariable UUID orderId,
            @PathVariable UUID attachmentId) {
        purchaseOrderService.deleteAttachment(orderId, attachmentId);
        return ResponseEntity.ok(ApiResponse.success("Attachment deleted successfully"));
    }
}
