package com.ebee.mailbox.dto;

import java.time.Instant;

/** {@code toEmails} is who the mail went to, which is what the Outbox shows instead of the sender. */
public record InboxSummary(long uid, String fromName, String fromEmail, String toEmails, String subject,
                           Instant receivedAt, boolean read) {
}
