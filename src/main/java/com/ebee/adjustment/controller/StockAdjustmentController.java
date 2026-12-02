package com.ebee.adjustment.controller;

import com.ebee.adjustment.dto.AdjustmentDtos.CreateRequest;
import com.ebee.adjustment.dto.AdjustmentDtos.Detail;
import com.ebee.adjustment.dto.AdjustmentDtos.Summary;
import com.ebee.adjustment.dto.AdjustmentDtos.Type;
import com.ebee.adjustment.service.StockAdjustmentService;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/** Stock adjustment documents (/api/stock-adjustments). Admin only. */
@RestController
@RequestMapping("/api/stock-adjustments")
public class StockAdjustmentController {

    private final StockAdjustmentService adjustments;

    public StockAdjustmentController(StockAdjustmentService adjustments) {
        this.adjustments = adjustments;
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Detail>> create(@Valid @RequestBody CreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Adjustment saved", adjustments.create(request)));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Page<Summary>>> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID locationId,
            @RequestParam(required = false) Type type,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success("Stock adjustments",
                adjustments.list(from, to, locationId, type, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 200)))));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Detail>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Stock adjustment", adjustments.get(id)));
    }
}
