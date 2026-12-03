package com.ebee.assistant.controller;

import com.ebee.assistant.dto.AssistantAskRequest;
import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.service.AssistantService;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/assistant")
@PreAuthorize("hasRole('ADMIN')")
public class AssistantController {

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<AssistantHomeResponse>> home() {
        return ResponseEntity.ok(ApiResponse.success("Assistant ready", assistantService.home()));
    }

    @PostMapping("/ask")
    public ResponseEntity<ApiResponse<AssistantReply>> ask(@Valid @RequestBody AssistantAskRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Answered", assistantService.ask(request)));
    }
}
