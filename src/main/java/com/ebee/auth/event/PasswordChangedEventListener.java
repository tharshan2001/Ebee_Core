package com.ebee.auth.event;

import com.ebee.notification.NotificationPort;
import com.ebee.user.entity.User;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.Set;

@Slf4j
@Component
@RequiredArgsConstructor
public class PasswordChangedEventListener {

    private final NotificationPort notificationPort;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onPasswordChanged(PasswordChangedEvent event) {
        User user = event.getUser();
        try {
            String time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM dd, yyyy\nHH:mm"));
            notificationPort.notifyUser(user, "Your password was changed", "password-changed",
                    Map.of("firstName", user.getFirstName(), "changeTime", time, "email", user.getEmail()),
                    Set.of());
        } catch (Exception e) {
            log.error("Failed to send password changed alert to {}: {}", user.getEmail(), e.getMessage(), e);
        }
    }
}
