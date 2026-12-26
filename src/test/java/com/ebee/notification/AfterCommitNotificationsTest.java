package com.ebee.notification;

import com.ebee.notification.model.SmsRequest;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Nobody is told about a change that was not saved. */
class AfterCommitNotificationsTest {

    private final NotificationService sender = mock(NotificationService.class);
    private final AfterCommitNotifications notifications = new AfterCommitNotifications(sender);
    private final SmsRequest sms = SmsRequest.builder().phoneNumbers(List.of("0771234567")).message("Hi").build();
    private final TransactionTemplate tx = new TransactionTemplate(transactions());

    @Test
    void waitsForTheCommit() {
        tx.executeWithoutResult(status -> {
            notifications.sendSms(sms);
            verify(sender, never()).sendSms(sms);
        });
        verify(sender).sendSms(sms);
    }

    @Test
    void saysNothingWhenTheChangeIsRolledBack() {
        tx.executeWithoutResult(status -> {
            notifications.sendSms(sms);
            status.setRollbackOnly();
        });
        verify(sender, never()).sendSms(sms);
    }

    @Test
    void sendsAtOnceOutsideATransaction() {
        notifications.sendSms(sms);
        verify(sender).sendSms(sms);
    }

    private static PlatformTransactionManager transactions() {
        return new AbstractPlatformTransactionManager() {
            @Override protected Object doGetTransaction() { return new Object(); }
            @Override protected void doBegin(Object transaction, TransactionDefinition definition) { }
            @Override protected void doCommit(DefaultTransactionStatus status) { }
            @Override protected void doRollback(DefaultTransactionStatus status) { }
        };
    }
}
