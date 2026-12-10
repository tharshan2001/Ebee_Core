package com.ebee.expense.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class ExpenseChangedEventListener {

    public static final String TOPIC = "/topic/expenses";
    private static final Logger log = LoggerFactory.getLogger(ExpenseChangedEventListener.class);

    private final SimpMessagingTemplate messagingTemplate;

    public ExpenseChangedEventListener(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onExpenseChanged(ExpenseChangedEvent event) {
        try {
            messagingTemplate.convertAndSend(TOPIC, event);
        } catch (Exception e) {
            log.warn("Failed to broadcast expense change: {}", e.getMessage());
        }
    }
}
