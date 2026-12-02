package com.ebee.product.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.product.service.VariationService;
import com.ebee.product.dto.ProductResponse;
import com.ebee.product.service.ProductService;
import com.ebee.product.dto.VariationDtos.AddVariationsRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Variations of a variable product (/api/products/{id}/variations). */
@RestController
@RequestMapping("/api/products/{headerId}/variations")
public class VariationController {

    private final VariationService variations;
    private final ProductService products;

    public VariationController(VariationService variations, ProductService products) {
        this.variations = variations;
        this.products = products;
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN','AGENT')")
    public ResponseEntity<ApiResponse<List<ProductResponse>>> list(@PathVariable UUID headerId) {
        List<ProductResponse> out = variations.variationsOf(headerId).stream()
                .map(v -> products.getProductById(v.getId())).toList();
        return ResponseEntity.ok(ApiResponse.success("Variations", out));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<List<ProductResponse>>> add(@PathVariable UUID headerId,
                                                                  @Valid @RequestBody AddVariationsRequest request) {
        List<ProductResponse> out = variations.addVariations(headerId, request.variations()).stream()
                .map(v -> products.getProductById(v.getId())).toList();
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Variations added", out));
    }
}
