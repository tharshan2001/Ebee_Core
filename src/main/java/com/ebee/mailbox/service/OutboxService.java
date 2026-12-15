package com.ebee.mailbox.service;

import com.ebee.mailbox.dto.SendMailRequest;
import com.ebee.mailbox.dto.SendMailResult;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;

/**
 * Sends mail from info@ebee.lk through the mail relay, then files a copy under Sent Mail so the Outbox, and Gmail
 * itself, can show it. Nothing is stored here.
 */
@Service
public class OutboxService {

    private static final Logger log = LoggerFactory.getLogger(OutboxService.class);
    private static final int MAX_RECIPIENTS = 5;

    private final JavaMailSender mailSender;
    private final ImapMailbox mailbox;

    public OutboxService(JavaMailSender mailSender, ImapMailbox mailbox) {
        this.mailSender = mailSender;
        this.mailbox = mailbox;
    }

    public SendMailResult send(SendMailRequest request) {
        InternetAddress[] to = recipients(request.to());
        String subject = request.subject().strip();
        if (subject.isEmpty() || subject.contains("\r") || subject.contains("\n")) {
            throw new IllegalArgumentException("The subject must be one line");
        }
        if (request.body().isBlank()) {
            throw new IllegalArgumentException("Write the mail");
        }

        MimeMessage message = mailSender.createMimeMessage();
        try {
            MimeMessageHelper helper = new MimeMessageHelper(message, "UTF-8");
            helper.setFrom(mailbox.properties().address());
            helper.setTo(to);
            helper.setSubject(subject);
            helper.setText(request.body(), false);
            if (request.replyToUid() != null) {
                thread(message, request.replyToUid());
            }
            mailSender.send(message);
        } catch (MessagingException | MailException e) {
            log.warn("Could not send mail: {}", e.getMessage());
            throw new IllegalStateException("Couldn't send the mail. Check the address and try again.");
        }
        return new SendMailResult(saveCopy(message));
    }

    private static InternetAddress[] recipients(String list) {
        try {
            InternetAddress[] parsed = InternetAddress.parse(list, true);
            if (parsed.length == 0 || parsed.length > MAX_RECIPIENTS) {
                throw new IllegalArgumentException("Send to between 1 and " + MAX_RECIPIENTS + " addresses");
            }
            for (InternetAddress address : parsed) {
                if (!address.getAddress().contains("@")) {
                    throw new IllegalArgumentException(address.getAddress() + " is not an email address");
                }
            }
            return parsed;
        } catch (AddressException e) {
            throw new IllegalArgumentException("Check the email address: " + e.getRef());
        }
    }

    /** Marks this mail as an answer to an inbox mail, so mail apps keep the two in one conversation. */
    private void thread(MimeMessage message, long uid) throws MessagingException {
        String[] ids = mailbox.inFolder("INBOX", Folder.READ_ONLY, folder -> {
            Message original = ((UIDFolder) folder).getMessageByUID(uid);
            if (original == null) {
                return null;
            }
            String[] id = original.getHeader("Message-ID");
            String[] references = original.getHeader("References");
            return id == null ? null : new String[] {id[0], references == null ? null : references[0]};
        });
        if (ids != null) {
            message.setHeader("In-Reply-To", ids[0]);
            message.setHeader("References", ids[1] == null ? ids[0] : ids[1] + " " + ids[0]);
        }
    }

    /** The mail has already gone out, so a failure here is reported, not thrown. */
    private boolean saveCopy(MimeMessage message) {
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
