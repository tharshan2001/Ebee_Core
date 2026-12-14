package com.ebee.checkout.controller;

import com.ebee.checkout.dto.CheckoutDtos;
import com.ebee.checkout.service.DeliveryRateService;
import com.ebee.checkout.service.VoucherService;
import com.ebee.common.enums.District;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** The office's settings for online checkout. */
@RestController
@RequestMapping("/api/checkout")
@PreAuthorize("hasRole('ADMIN')")
public class CheckoutAdminController {

    private final DeliveryRateService rates;
    private final VoucherService vouchers;

    public CheckoutAdminController(DeliveryRateService rates, VoucherService vouchers) {
        this.rates = rates;
        this.vouchers = vouchers;
    }

    @GetMapping("/delivery-rates")
    public ResponseEntity<ApiResponse<List<CheckoutDtos.Rate>>> rates() {
        return ResponseEntity.ok(ApiResponse.success("Delivery rates", rates.list()));
    }

    @PutMapping("/delivery-rates/{district}")
    public ResponseEntity<ApiResponse<CheckoutDtos.Rate>> updateRate(@PathVariable String district,
                                                                     @Valid @RequestBody CheckoutDtos.RateUpdate body) {
        return ResponseEntity.ok(ApiResponse.success("Saved", rates.update(District.fromDisplayName(district), body)));
    }

    @GetMapping("/vouchers")
    public ResponseEntity<ApiResponse<List<CheckoutDtos.VoucherResponse>>> vouchers() {
        return ResponseEntity.ok(ApiResponse.success("Vouchers", vouchers.list()));
    }

    @PostMapping("/vouchers")
    public ResponseEntity<ApiResponse<CheckoutDtos.VoucherResponse>> create(
            @Valid @RequestBody CheckoutDtos.VoucherRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Voucher created", vouchers.create(body)));
    }

    @PutMapping("/vouchers/{id}")
    public ResponseEntity<ApiResponse<CheckoutDtos.VoucherResponse>> update(
            @PathVariable UUID id, @Valid @RequestBody CheckoutDtos.VoucherRequest body) {
        return ResponseEntity.ok(ApiResponse.success("Saved", vouchers.update(id, body)));
    }
}
