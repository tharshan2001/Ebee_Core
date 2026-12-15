package com.ebee.reminder.service;

import com.ebee.auth.config.JwtProperties;
import com.ebee.notification.config.NotificationProperties;
import com.ebee.reminder.entity.Reminder;
import com.ebee.reminder.enums.ReminderStatus;
import com.ebee.reminder.repository.ReminderRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReminderActionLinksTest {

    private final ReminderRepository repo = mock(ReminderRepository.class);
    private final ReminderActionLinks links = new ReminderActionLinks(
            new JwtProperties("s".repeat(40), "r".repeat(40), null, null), new NotificationProperties(), repo);
    private final Reminder reminder = new Reminder();

    ReminderActionLinksTest() {
        reminder.setId(UUID.randomUUID());
        reminder.setTitle("Pay supplier");
        reminder.setStatus(ReminderStatus.PENDING);
        reminder.setReminderDate(LocalDate.now());
        reminder.setAlertSent(true);
        when(repo.findById(reminder.getId())).thenReturn(Optional.of(reminder));
    }

    private String token(ReminderActionLinks.Action action) {
        String link = links.link(reminder, action);
        assertThat(link).startsWith("https://ebee.lk/api/reminder-actions/");
        return link.substring(link.lastIndexOf('/') + 1);
    }

    @Test
    void doneCompletesTheReminder() {
        links.perform(token(ReminderActionLinks.Action.DONE));
        assertThat(reminder.getStatus()).isEqualTo(ReminderStatus.COMPLETED);
        assertThat(reminder.getCompletedAt()).isNotNull();
    }

    @Test
    void snoozeMovesItFifteenMinutesOnAndAlertsAgain() {
        links.perform(token(ReminderActionLinks.Action.SNOOZE));
        assertThat(reminder.getStatus()).isEqualTo(ReminderStatus.PENDING);
        assertThat(reminder.getAlertSent()).isFalse();
        assertThat(reminder.getReminderTime()).isNotNull();
    }

    @Test
    void aTamperedOrForeignTokenIsRefused() {
        String token = token(ReminderActionLinks.Action.DONE);
        assertThatThrownBy(() -> links.perform(token + "x")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> links.perform("not-a-token")).isInstanceOf(IllegalArgumentException.class);
        assertThat(reminder.getStatus()).isEqualTo(ReminderStatus.PENDING);
    }

    @Test
    void aCancelledReminderCannotBeSnoozed() {
        reminder.setStatus(ReminderStatus.CANCELLED);
        assertThatThrownBy(() -> links.perform(token(ReminderActionLinks.Action.SNOOZE)))
                .isInstanceOf(IllegalStateException.class);
    }
}
