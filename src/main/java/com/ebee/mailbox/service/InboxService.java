package com.ebee.mailbox.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.mailbox.config.InboxProperties;
import com.ebee.mailbox.dto.InboxMessage;
import com.ebee.mailbox.dto.InboxSummary;
import jakarta.mail.Address;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.FlagTerm;
import jakarta.mail.search.OrTerm;
import jakarta.mail.search.RecipientStringTerm;
import jakarta.mail.search.SearchTerm;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Properties;

/**
 * Reads the inbox live; nothing is stored. The mailbox may hold other mail too, so only mail addressed to
 * {@code app.inbox.address} is ever listed or opened, and it is opened read-only so nothing is marked as read.
 */
@Service
public class InboxService {

    private static final Logger log = LoggerFactory.getLogger(InboxService.class);
    private static final int MAX_PAGE_SIZE = 50;
    private static final String TIMEOUT_MS = "15000";

    private final InboxProperties properties;

    public InboxService(InboxProperties properties) {
        this.properties = properties;
    }

    public Page<InboxSummary> list(int page, int size, boolean unreadOnly) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        return withInbox(folder -> {
            SearchTerm term = unreadOnly
                    ? new AndTerm(addressedToUs(), new FlagTerm(new Flags(Flags.Flag.SEEN), false))
                    : addressedToUs();
            Message[] found = folder.search(term);
            // The server returns oldest first; pages run newest first.
            int end = (int) Math.max(found.length - pageable.getOffset(), 0);
            int start = Math.max(end - pageable.getPageSize(), 0);
            Message[] slice = Arrays.copyOfRange(found, start, end);

            FetchProfile profile = new FetchProfile();
            profile.add(FetchProfile.Item.ENVELOPE);
            profile.add(FetchProfile.Item.FLAGS);
            profile.add(UIDFolder.FetchProfileItem.UID);
            folder.fetch(slice, profile);

            List<InboxSummary> summaries = new ArrayList<>(slice.length);
            for (int i = slice.length - 1; i >= 0; i--) {
                Message message = slice[i];
                InternetAddress from = sender(message);
                summaries.add(new InboxSummary(((UIDFolder) folder).getUID(message), name(from), email(from),
                        message.getSubject(), receivedAt(message), message.isSet(Flags.Flag.SEEN)));
            }
            return new PageImpl<>(summaries, pageable, found.length);
        });
    }

    public InboxMessage get(long uid) {
        return withInbox(folder -> {
            Message message = ((UIDFolder) folder).getMessageByUID(uid);
            if (message == null || !message.match(addressedToUs())) {
                throw new ResourceNotFoundException("Mail not found");
            }
            InternetAddress from = sender(message);
            MailContent content = MailContent.of(message);
            return new InboxMessage(uid, name(from), email(from), message.getSubject(), receivedAt(message),
                    content.html(), content.text(), content.attachments());
        });
    }

    private SearchTerm addressedToUs() {
        return new OrTerm(
                new RecipientStringTerm(Message.RecipientType.TO, properties.address()),
                new RecipientStringTerm(Message.RecipientType.CC, properties.address()));
    }

    private <T> T withInbox(FolderWork<T> work) {
        if (!properties.configured()) {
            throw new IllegalStateException("The inbox is not set up yet. Add the mailbox login to the server settings.");
        }
        String protocol = properties.ssl() ? "imaps" : "imap";
        Properties settings = new Properties();
        settings.put("mail." + protocol + ".connectiontimeout", TIMEOUT_MS);
        settings.put("mail." + protocol + ".timeout", TIMEOUT_MS);
        // Ask for content with PEEK, so reading it here does not mark it as read in the mailbox.
        settings.put("mail." + protocol + ".peek", "true");
        if (properties.ssl()) {
            settings.put("mail.imaps.ssl.checkserveridentity", "true");
        }
        try (Store store = Session.getInstance(settings).getStore(protocol)) {
            store.connect(properties.host(), properties.port(), properties.username(), properties.password());
            try (Folder folder = store.getFolder("INBOX")) {
                folder.open(Folder.READ_ONLY);
                return work.apply(folder);
            }
        } catch (MessagingException | IOException e) {
            log.warn("Could not read the inbox: {}", e.getMessage());
            throw new IllegalStateException("Couldn't open the mailbox. Try again, or check its login in the server settings.");
        }
    }

    private static InternetAddress sender(Message message) throws MessagingException {
        Address[] from = message.getFrom();
        return from != null && from.length > 0 && from[0] instanceof InternetAddress address ? address : null;
    }

    private static String name(InternetAddress address) {
        return address == null ? null : address.getPersonal();
    }

    private static String email(InternetAddress address) {
        return address == null ? null : address.getAddress();
    }

    private static Instant receivedAt(Message message) throws MessagingException {
        Date date = message.getReceivedDate() != null ? message.getReceivedDate() : message.getSentDate();
        return date == null ? null : date.toInstant();
    }

    @FunctionalInterface
    private interface FolderWork<T> {
        T apply(Folder folder) throws MessagingException, IOException;
    }
}
