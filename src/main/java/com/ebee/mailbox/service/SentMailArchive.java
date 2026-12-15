package com.ebee.mailbox.service;

import com.ebee.notification.sender.email.SentMailCopier;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Files a copy of every mail sent from info@ebee.lk under Sent Mail in the mailbox, so the Outbox shows it. Mail
 * sent through the relay (Resend) never reaches Sent Mail by itself.
 */
@Service
public class SentMailArchive implements SentMailCopier {

    private static final Logger log = LoggerFactory.getLogger(SentMailArchive.class);

    private final ImapMailbox mailbox;

    public SentMailArchive(ImapMailbox mailbox) {
        this.mailbox = mailbox;
    }

    /** The mail has already gone out, so a failure here is reported, not thrown. Does nothing when no mailbox is set up. */
    @Override
    public boolean save(MimeMessage message) {
        if (!mailbox.properties().configured()) {
            return false;
        }
        try {
            return mailbox.withStore(store -> {
                try (Folder folder = store.getFolder(mailbox.properties().sentFolder())) {
                    if (!folder.exists()) {
                        folder.create(Folder.HOLDS_MESSAGES);
                    }
                    folder.open(Folder.READ_WRITE);
                    message.setFlag(Flags.Flag.SEEN, true);
                    folder.appendMessages(new Message[] {message});
                    return true;
                }
            });
        } catch (RuntimeException e) {
            log.warn("Mail was sent but its copy was not saved: {}", e.getMessage());
            return false;
        }
    }
}
