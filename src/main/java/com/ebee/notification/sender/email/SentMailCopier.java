package com.ebee.notification.sender.email;

import jakarta.mail.internet.MimeMessage;

/** Keeps a copy of a mail that has been sent. Failing to keep one must never fail the send. */
public interface SentMailCopier {
    boolean save(MimeMessage message);
}
