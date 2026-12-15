package com.ebee.reminder.repository;

import com.ebee.reminder.entity.Reminder;
import com.ebee.support.RealDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.assertj.core.api.Assertions.assertThat;

/** A reminder with email and SMS off must still reach the scheduler, which raises the in-app alert. */
@Transactional
class ReminderAlertQueryTest extends RealDatabaseTest {

    @Autowired
    private ReminderRepository reminderRepository;

    private Reminder appOnly(LocalTime time) {
        return reminderRepository.save(Reminder.builder()
                .user(admin).title("Call " + suffix)
                .reminderDate(LocalDate.now()).reminderTime(time)
                .sendEmail(false).sendSms(false)
                .status(com.ebee.reminder.enums.ReminderStatus.PENDING)
                .priority(com.ebee.reminder.enums.ReminderPriority.MEDIUM)
                .alertSent(false).earlyAlertSent(false)
                .build());
    }

    @Test
    void dueReminderWithoutEmailOrSmsIsFound() {
        Reminder reminder = appOnly(LocalTime.of(9, 0));

        assertThat(reminderRepository.findPendingRemindersForAlert(LocalDate.now(), LocalTime.of(9, 1)))
                .contains(reminder);
    }

    @Test
    void upcomingReminderWithoutEmailOrSmsIsFound() {
        Reminder reminder = appOnly(LocalTime.of(9, 3));

        assertThat(reminderRepository.findPendingRemindersForEarlyAlert(
                LocalDate.now(), LocalTime.of(9, 0), LocalTime.of(9, 5))).contains(reminder);
    }
}
