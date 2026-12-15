package com.ebee.mailbox.service;

import com.ebee.mailbox.config.InboxProperties;
import com.ebee.notification.sender.email.SentMailCopier;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.ReceivedDateTerm;
import jakarta.mail.search.ComparisonTerm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/**
 * Files a copy of mail sent from info@ebee.lk, so the Outbox can show it: mail sent through the relay (Resend)
 * never reaches the mailbox by itself. Admin-written mail goes under Sent Mail. Automatic mail goes into its own
 * folder, so Sent Mail stays clean, and is deleted there after a few weeks so the mailbox does not fill up.
 */
@Service
public class SentMailArchive implements SentMailCopier {

    private static final Logger log = LoggerFactory.getLogger(SentMailArchive.class);
    private static final Pattern SECRET_SUBJECT = Pattern.compile("^ebee code for|password", Pattern.CASE_INSENSITIVE);
    private static final String HIDDEN = "The details of this mail are hidden because it carries a sign-in code or password.";

    private final ImapMailbox mailbox;
    private final AtomicLong lastCleanup = new AtomicLong();

    public SentMailArchive(ImapMailbox mailbox) {
        this.mailbox = mailbox;
    }

    /** Admin-written mail, kept whole under Sent Mail. */
    public boolean saveSent(MimeMessage message) {
        return file(mailbox.properties().sentFolder(), message, false);
    }

    /** Automatic mail, with any sign-in code or password hidden, in the system folder. */
    @Override
    public boolean save(MimeMessage message) {
        return file(mailbox.properties().systemFolder(), message, true);
    }

    /** The mail has already gone out, so a failure here is reported, not thrown. Does nothing when no mailbox is set up. */
    private boolean file(String folderName, MimeMessage original, boolean system) {
        if (!mailbox.properties().configured()) {
            return false;
        }
        try {
            MimeMessage message = system ? withoutSecrets(original) : original;
            boolean saved = mailbox.withStore(store -> {
                try (Folder folder = store.getFolder(folderName)) {
                    if (!folder.exists()) {
                        folder.create(Folder.HOLDS_MESSAGES);
                    }
                    folder.open(Folder.READ_WRITE);
                    message.setFlag(Flags.Flag.SEEN, true);
                    folder.appendMessages(new Message[] {message});
                    return true;
                }
            });
            if (system) {
                cleanUp(folderName);
            }
            return saved;
        } catch (MessagingException | RuntimeException e) {
            log.warn("Mail was sent but its copy was not saved: {}", e.getMessage());
            return false;
        }
    }

    private static MimeMessage withoutSecrets(MimeMessage original) throws MessagingException {
        String subject = original.getSubject();
        if (subject == null || !SECRET_SUBJECT.matcher(subject).find()) {
            return original;
        }
        MimeMessage copy = new MimeMessage(original);
        copy.setText(HIDDEN, "UTF-8");
        copy.saveChanges();
        return copy;
    }

    /** Deletes system mail past its retention, at most once a day. Only the system folder is ever touched. */
    private void cleanUp(String folderName) {
        if (folderName.equalsIgnoreCase("INBOX") || folderName.equalsIgnoreCase(mailbox.properties().sentFolder())) {
            log.warn("Not clearing old mail: the system folder must be separate from the inbox and Sent Mail");
            return;
        }
        long now = System.currentTimeMillis();
        long last = lastCleanup.get();
        if (now - last < Duration.ofDays(1).toMillis() || !lastCleanup.compareAndSet(last, now)) {
            return;
        }
        Date cutoff = Date.from(Instant.now().minus(Duration.ofDays(mailbox.properties().systemRetentionDays())));
        try {
            mailbox.inFolder(folderName, Folder.READ_WRITE, folder -> {
                Message[] old = folder.search(new ReceivedDateTerm(ComparisonTerm.LT, cutoff));
                if (old.length > 0) {
                    folder.setFlags(old, new Flags(Flags.Flag.DELETED), true);
                    folder.expunge();
                }
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("Could not clear old system mail: {}", e.getMessage());
        }
    }
}
