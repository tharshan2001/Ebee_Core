package com.ebee.assistant.controller;

import com.ebee.assistant.dto.ActionPreview;
import com.ebee.assistant.service.ActionService;
import com.ebee.common.response.ApiResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** The only way Mr. Buzz changes anything. Called by buttons in the panel, never by the model. */
@RestController
@RequestMapping("/api/assistant/actions")
@PreAuthorize("hasRole('ADMIN')")
public class AssistantActionController {

    private final ActionService actionService;

    public AssistantActionController(ActionService actionService) {
        this.actionService = actionService;
    }

    @PostMapping("/{id}/approve")
    public ResponseEntity<ApiResponse<ActionPreview>> approve(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success("Done", actionService.approve(id)));
    }

    @PostMapping("/{id}/reject")
    public ResponseEntity<ApiResponse<Void>> reject(@PathVariable UUID id) {
        actionService.reject(id);
        return ResponseEntity.ok(ApiResponse.success("Rejected. Nothing was changed."));
    }
}
