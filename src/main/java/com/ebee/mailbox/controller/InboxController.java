package com.ebee.mailbox.controller;

import com.ebee.common.response.ApiResponse;
import com.ebee.mailbox.dto.InboxMessage;
import com.ebee.mailbox.dto.InboxSummary;
import com.ebee.mailbox.dto.SendMailRequest;
import com.ebee.mailbox.dto.SendMailResult;
import com.ebee.mailbox.enums.Mailbox;
import com.ebee.mailbox.service.InboxService;
import com.ebee.mailbox.service.OutboxService;
import jakarta.validation.Valid;
import org.springframework.data.domain.Page;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/inbox")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class InboxController {

    private final InboxService inboxService;
    private final OutboxService outboxService;

    public InboxController(InboxService inboxService, OutboxService outboxService) {
        this.inboxService = inboxService;
        this.outboxService = outboxService;
    }

    /** {@code box} is {@code inbox} (mail to info@ebee.lk) or {@code sent} (mail from it). */
    @GetMapping
    public ResponseEntity<ApiResponse<Page<InboxSummary>>> list(
            @RequestParam(defaultValue = "inbox") String box,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(defaultValue = "false") boolean unread) {
        return ResponseEntity.ok(ApiResponse.success("Mail retrieved",
                inboxService.list(Mailbox.parse(box), page, size, unread)));
    }

    /** The first words of each listed mail, asked for after the list has loaded so the list itself stays quick. */
    @GetMapping("/previews")
    public ResponseEntity<ApiResponse<Map<Long, String>>> previews(
            @RequestParam(defaultValue = "inbox") String box, @RequestParam List<Long> uids) {
        return ResponseEntity.ok(ApiResponse.success("Previews retrieved", inboxService.previews(Mailbox.parse(box), uids)));
    }

    @GetMapping("/{uid}")
    public ResponseEntity<ApiResponse<InboxMessage>> get(
            @PathVariable long uid, @RequestParam(defaultValue = "inbox") String box) {
        return ResponseEntity.ok(ApiResponse.success("Mail retrieved", inboxService.get(Mailbox.parse(box), uid)));
    }

    @PostMapping("/send")
    public ResponseEntity<ApiResponse<SendMailResult>> send(@Valid @RequestBody SendMailRequest request) {
        return ResponseEntity.ok(ApiResponse.success("Mail sent", outboxService.send(request)));
    }
}
