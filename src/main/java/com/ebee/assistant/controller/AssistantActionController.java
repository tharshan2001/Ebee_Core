package com.ebee.assistant.controller;

import com.ebee.assistant.dto.PurchaseDraft;
import com.ebee.assistant.dto.PurchasePreview;
import com.ebee.assistant.service.PurchaseActionService;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The only way Mr. Buzz changes anything. Called by buttons in the panel, never by the model. */
@RestController
@RequestMapping("/api/assistant/actions")
@PreAuthorize("hasRole('ADMIN')")
public class AssistantActionController {

    private final PurchaseActionService purchaseActionService;

    public AssistantActionController(PurchaseActionService purchaseActionService) {
        this.purchaseActionService = purchaseActionService;
    }

    @PostMapping("/purchase")
    public ResponseEntity<ApiResponse<PurchasePreview>> prepare(@Valid @RequestBody PurchaseDraft draft) {
        return ResponseEntity.ok(ApiResponse.success("Ready for approval", purchaseActionService.prepare(draft)));
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<ApiResponse<PurchasePreview>> approve(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Purchase order created", purchaseActionService.approve(id)));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<ApiResponse<Void>> reject(@PathVariable UUID id) {
        purchaseActionService.reject(id);
        return ResponseEntity.ok(ApiResponse.success("Rejected. Nothing was created."));
    }
}
