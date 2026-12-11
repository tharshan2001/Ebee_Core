package com.ebee.notification;

import com.ebee.alert.enums.AlertType;
import com.ebee.notification.model.PushRequest;
import com.ebee.user.entity.User;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Tells a driver or an agent about something twice over: an alert in the app and a push to the phone. */
@Component
public class DriverNotifier {

    private final NotificationPort notificationPort;

    public DriverNotifier(NotificationPort notificationPort) {
        this.notificationPort = notificationPort;
    }

    public void notify(User user, String fcmToken, AlertType type, String title, String message,
                       UUID referenceId, String referenceType) {
        notificationPort.createInternalAlert(user, title, message, type, referenceId, referenceType);
        if (fcmToken == null) {
            return;
        }
        PushRequest push = new PushRequest(fcmToken, title, message,
                Map.of("type", type.name().toLowerCase(Locale.ROOT), "referenceId", referenceId.toString()));
        // The app reloads when the push lands, so it must not arrive before the change is saved.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notificationPort.sendPush(push);
                }
            });
        } else {
            notificationPort.sendPush(push);
        }
    }
}
