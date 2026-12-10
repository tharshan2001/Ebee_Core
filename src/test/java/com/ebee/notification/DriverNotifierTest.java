package com.ebee.notification;

import com.ebee.alert.enums.AlertType;
import com.ebee.notification.model.PushRequest;
import com.ebee.user.entity.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DriverNotifierTest {

    private final NotificationPort port = mock(NotificationPort.class);
    private final DriverNotifier notifier = new DriverNotifier(port);
    private final User user = new User();
    private final UUID tripId = UUID.randomUUID();

    @AfterEach
    void endTransaction() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private void tell(String token) {
        notifier.notify(user, token, AlertType.TRIP_ASSIGNED, "New trip", "Colombo starts today.", tripId, "TRIP");
    }

    @Test
    void pushWaitsForTheChangeToBeSaved() {
        TransactionSynchronizationManager.initSynchronization();

        tell("token");

        verify(port).createInternalAlert(user, "New trip", "Colombo starts today.",
                AlertType.TRIP_ASSIGNED, tripId, "TRIP");
        verify(port, never()).sendPush(any());
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        ArgumentCaptor<PushRequest> push = ArgumentCaptor.forClass(PushRequest.class);
        verify(port).sendPush(push.capture());
        assertThat(push.getValue().data()).containsEntry("type", "trip_assigned")
                .containsEntry("referenceId", tripId.toString());
    }

    @Test
    void aDriverWithoutAPhoneStillGetsTheAlert() {
        tell(null);

        verify(port).createInternalAlert(user, "New trip", "Colombo starts today.",
                AlertType.TRIP_ASSIGNED, tripId, "TRIP");
        verify(port, never()).sendPush(any());
    }
}
