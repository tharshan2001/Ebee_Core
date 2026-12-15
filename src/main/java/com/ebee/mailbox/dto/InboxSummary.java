package com.ebee.mailbox.dto;

import java.time.Instant;

public record InboxSummary(long uid, String fromName, String fromEmail, String subject, Instant receivedAt,
                           boolean read) {
}
