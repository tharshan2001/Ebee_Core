package com.ebee.notification;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Tells the signed-in recipient that they have a new alert. */
@Component
public class AlertFeedListener {

    public static final String DESTINATION = "/queue/alerts";
    private static final Logger log = LoggerFactory.getLogger(AlertFeedListener.class);

    private final SimpMessagingTemplate messagingTemplate;

    public AlertFeedListener(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onAlertCreated(AlertCreatedEvent event) {
        try {
            messagingTemplate.convertAndSendToUser(event.recipientEmail(), DESTINATION, event);
        } catch (Exception e) {
            log.warn("Failed to send live alert: {}", e.getMessage());
        }
    }
}
