package com.ebee.common.live;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostRemove;
import jakarta.persistence.PostUpdate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Tells subscribers which records changed, whichever code path saved them. One message per topic
 * for each transaction, sent only once it has committed.
 */
public class LiveFeedListener {

    private static final Logger log = LoggerFactory.getLogger(LiveFeedListener.class);

    private final ObjectProvider<SimpMessagingTemplate> messaging;

    public LiveFeedListener(ObjectProvider<SimpMessagingTemplate> messaging) {
        this.messaging = messaging;
    }

    @PostPersist
    @PostUpdate
    @PostRemove
    public void changed(Object entity) {
        LiveFeed record = (LiveFeed) entity;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            send(record.liveTopic(), Set.of(record.getId()));
            return;
        }
        pending().computeIfAbsent(record.liveTopic(), topic -> new LinkedHashSet<>()).add(record.getId());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Set<UUID>> pending() {
        Map<String, Set<UUID>> pending = (Map<String, Set<UUID>>) TransactionSynchronizationManager.getResource(this);
        if (pending != null) {
            return pending;
        }
        Map<String, Set<UUID>> fresh = new LinkedHashMap<>();
        TransactionSynchronizationManager.bindResource(this, fresh);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            // A transaction started inside this one keeps its own list.
            @Override
            public void suspend() {
                TransactionSynchronizationManager.unbindResource(LiveFeedListener.this);
            }

            @Override
            public void resume() {
                TransactionSynchronizationManager.bindResource(LiveFeedListener.this, fresh);
            }

            @Override
            public void afterCommit() {
                fresh.forEach(LiveFeedListener.this::send);
            }

            @Override
            public void afterCompletion(int status) {
                TransactionSynchronizationManager.unbindResourceIfPossible(LiveFeedListener.this);
            }
        });
        return fresh;
    }

    private void send(String topic, Set<UUID> ids) {
        SimpMessagingTemplate template = messaging.getIfAvailable();
        if (template == null) {
            return;
        }
        try {
            template.convertAndSend(topic, Map.of("ids", ids));
        } catch (Exception e) {
            log.warn("Failed to announce changes on {}: {}", topic, e.getMessage());
        }
    }
}
