package com.ebee.finance.controller;

import com.ebee.common.repeat.BookOnce;
import com.ebee.common.response.ApiResponse;
import com.ebee.finance.dto.VatPaymentRequest;
import com.ebee.finance.dto.VatPaymentResponse;
import com.ebee.finance.service.VatPaymentService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/finance/vat-payments")
public class VatPaymentController {

    private final VatPaymentService vatPayments;

    public VatPaymentController(VatPaymentService vatPayments) {
        this.vatPayments = vatPayments;
    }

    @BookOnce
    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<VatPaymentResponse>> pay(@Valid @RequestBody VatPaymentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("VAT payment recorded", vatPayments.pay(request)));
    }
}
