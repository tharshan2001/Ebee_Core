package com.ebee.mailbox.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.mailbox.dto.InboxMessage;
import com.ebee.mailbox.dto.InboxSummary;
import com.ebee.mailbox.service.InboxService;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/inbox")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class InboxController {

    private final InboxService inboxService;

    public InboxController(InboxService inboxService) {
        this.inboxService = inboxService;
    }

    @GetMapping
    public ResponseEntity<ApiResponse<Page<InboxSummary>>> list(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "false") boolean unread) {
        return ResponseEntity.ok(ApiResponse.success("Inbox retrieved", inboxService.list(page, size, unread)));
    }

    @GetMapping("/{uid}")
    public ResponseEntity<ApiResponse<InboxMessage>> get(@PathVariable long uid) {
        return ResponseEntity.ok(ApiResponse.success("Mail retrieved", inboxService.get(uid)));
    }
}
