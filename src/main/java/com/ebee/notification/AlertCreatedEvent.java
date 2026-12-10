package com.ebee.notification;

import java.util.UUID;

public record AlertCreatedEvent(String recipientEmail, UUID alertId, String title, String message, String type) {
}
