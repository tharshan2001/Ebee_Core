package com.ebee.product.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.product.service.TemplateService;
import com.ebee.product.dto.VariationDtos.TemplateRequest;
import com.ebee.product.dto.VariationDtos.TemplateResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Variation templates (/api/variation-templates). */
@RestController
@RequestMapping("/api/variation-templates")
public class TemplateController {

    private final TemplateService templates;

    public TemplateController(TemplateService templates) {
        this.templates = templates;
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<List<TemplateResponse>>> list() {
        return ResponseEntity.ok(ApiResponse.success("Variation templates", templates.list()));
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<TemplateResponse>> create(@Valid @RequestBody TemplateRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Template created", templates.create(r.name(), r.values())));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<TemplateResponse>> update(@PathVariable UUID id, @Valid @RequestBody TemplateRequest r) {
        return ResponseEntity.ok(ApiResponse.success("Template saved", templates.update(id, r.name(), r.values())));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<Void>> delete(@PathVariable UUID id) {
        templates.delete(id);
        return ResponseEntity.ok(ApiResponse.success("Template deleted"));
    }
}
