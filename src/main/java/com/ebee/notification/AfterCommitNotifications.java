package com.ebee.notification;

import com.ebee.agent.entity.Agent;
import com.ebee.alert.enums.AlertType;
import com.ebee.customer.entity.Customer;
import com.ebee.notification.model.EmailRequest;
import com.ebee.notification.model.PushRequest;
import com.ebee.notification.model.SmsRequest;
import com.ebee.user.entity.User;
import org.hibernate.Hibernate;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Holds every message back until the change it is about is saved, so nobody hears about an order that was
 * rolled back. Outside a transaction it goes at once. People are loaded first: by the time the message is
 * written, the session they came from is closed.
 */
@Primary
@Component
public class AfterCommitNotifications implements NotificationPort {

    private final NotificationService sender;

    public AfterCommitNotifications(NotificationService sender) {
        this.sender = sender;
    }

    private static void afterCommit(Runnable send) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isSynchronizationActive()) {
            send.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send.run();
            }
        });
    }

    private static void load(Agent agent) {
        Hibernate.initialize(agent);
        Hibernate.initialize(agent.getUser());
    }

    @Override
    public void sendEmail(EmailRequest request) {
        afterCommit(() -> sender.sendEmail(request));
    }

    @Override
    public void sendSms(SmsRequest request) {
        afterCommit(() -> sender.sendSms(request));
    }

    @Override
    public void sendPush(PushRequest request) {
        afterCommit(() -> sender.sendPush(request));
    }

    @Override
    public void notifyAgent(Agent agent, String subject, String message) {
        load(agent);
        afterCommit(() -> sender.notifyAgent(agent, subject, message));
    }

    @Override
    public void notifyAgent(Agent agent, String subject, String templateName, Map<String, String> placeholders,
                            Set<String> unescapedKeys) {
        load(agent);
        afterCommit(() -> sender.notifyAgent(agent, subject, templateName, placeholders, unescapedKeys));
    }

    @Override
    public void notifyUser(User user, String subject, String message) {
        Hibernate.initialize(user);
        afterCommit(() -> sender.notifyUser(user, subject, message));
    }

    @Override
    public void notifyUser(User user, String subject, String templateName, Map<String, String> placeholders,
                           Set<String> unescapedKeys) {
        Hibernate.initialize(user);
        afterCommit(() -> sender.notifyUser(user, subject, templateName, placeholders, unescapedKeys));
    }

    @Override
    public void sendHtmlEmail(String to, String subject, String template, Map<String, String> placeholders) {
        afterCommit(() -> sender.sendHtmlEmail(to, subject, template, placeholders));
    }

    @Override
    public void notifyCustomer(Customer customer, String subject, String message) {
        Hibernate.initialize(customer);
        afterCommit(() -> sender.notifyCustomer(customer, subject, message));
    }

    @Override
    public void notifyCustomer(Customer customer, String subject, String templateName, Map<String, String> placeholders,
                               Set<String> unescapedKeys) {
        Hibernate.initialize(customer);
        afterCommit(() -> sender.notifyCustomer(customer, subject, templateName, placeholders, unescapedKeys));
    }

    @Override
    public void createInternalAlert(User recipient, String title, String message, AlertType alertType,
                                    UUID referenceId, String referenceType) {
        Hibernate.initialize(recipient);
        afterCommit(() -> sender.createInternalAlert(recipient, title, message, alertType, referenceId, referenceType));
    }
}
