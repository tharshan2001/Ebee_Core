package com.ebee.mailbox.dto;

import java.time.Instant;
import java.util.List;

/** {@code html} comes straight from the sender: show it only in a sandboxed frame. */
public record InboxMessage(long uid, String fromName, String fromEmail, String toEmails, String subject,
                           Instant receivedAt, String html, String text, List<InboxAttachment> attachments) {
}
