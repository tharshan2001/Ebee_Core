package com.ebee.agent.application.controller;

import com.ebee.agent.application.dto.AgentApplicationRequest;
import com.ebee.agent.application.dto.AgentApplicationResponse;
import com.ebee.agent.application.service.AgentApplicationService;
import com.ebee.common.response.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/agent-applications")
@RequiredArgsConstructor
public class AgentApplicationController {

    private final AgentApplicationService service;

    @PostMapping
    public ResponseEntity<ApiResponse<AgentApplicationResponse>> create(@Valid @RequestBody AgentApplicationRequest request) {
        AgentApplicationResponse response = service.create(request);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.success("Application submitted successfully", response));
    }

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<List<AgentApplicationResponse>>> getAll() {
        List<AgentApplicationResponse> applications = service.getAll();
        return ResponseEntity.ok(ApiResponse.success("Applications retrieved successfully", applications));
    }

    @GetMapping("/page")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<com.ebee.common.response.PageResponse<AgentApplicationResponse>>> page(
            @RequestParam(required = false) String search,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok(ApiResponse.success("Applications retrieved successfully",
                com.ebee.common.response.PageResponse.from(service.search(search, org.springframework.data.domain.PageRequest.of(
                        com.ebee.common.util.PaginationUtils.safePage(page), com.ebee.common.util.PaginationUtils.safeSize(size))))));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<AgentApplicationResponse>> getById(@PathVariable UUID id) {
        var result = service.getById(id);
        if (!result.isSuccess()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.error(result.getMessage()));
        }
        return ResponseEntity.ok(ApiResponse.success("Application retrieved successfully", result.getData()));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
