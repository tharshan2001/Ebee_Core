package com.ebee.common.live;

import com.ebee.driver.config.TopicAuthorizationRegistry;
import com.ebee.user.enums.RoleType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LiveFeedListenerTest {

    private final SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<SimpMessagingTemplate> provider = mock(ObjectProvider.class);
    private final LiveFeedListener listener = new LiveFeedListener(provider);

    private static LiveFeed record(UUID id) {
        return new LiveFeed() {
            public UUID getId() {
                return id;
            }

            public String liveTopic() {
                return "/topic/commissions";
            }
        };
    }

    @AfterEach
    void endTransaction() {
        TransactionSynchronizationManager.unbindResourceIfPossible(listener);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void aTransactionAnnouncesOnceAfterItCommits() {
        when(provider.getIfAvailable()).thenReturn(template);
        TransactionSynchronizationManager.initSynchronization();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();

        listener.changed(record(first));
        listener.changed(record(second));
        listener.changed(record(first));

        verify(template, never()).convertAndSend(anyString(), any(Object.class));
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(template).convertAndSend("/topic/commissions",
                (Object) Map.of("ids", new LinkedHashSet<>(List.of(first, second))));
    }

    @Test
    void everyFeedIsForAdminsOnly() {
        TopicAuthorizationRegistry registry = new TopicAuthorizationRegistry();
        for (String topic : List.of("order-changes", "commissions", "agent-applications", "drivers",
                "supplier-dues", "expenses")) {
            assertThat(registry.getAllowedRoles("/topic/" + topic))
                    .contains(Set.of(RoleType.ADMIN, RoleType.SUPER_ADMIN));
        }
    }
}
