package com.ebee.mailbox.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.mailbox.dto.InboxMessage;
import com.ebee.mailbox.dto.InboxSummary;
import com.ebee.mailbox.enums.Mailbox;
import jakarta.mail.Address;
import jakarta.mail.FetchProfile;
import jakarta.mail.Flags;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.search.AndTerm;
import jakarta.mail.search.FlagTerm;
import jakarta.mail.search.FromStringTerm;
import jakarta.mail.search.OrTerm;
import jakarta.mail.search.RecipientStringTerm;
import jakarta.mail.search.SearchTerm;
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
import java.util.stream.Collectors;

/**
 * Reads the inbox and the outbox live; nothing is stored. The mailbox may hold other mail too, so only mail to
 * or from {@code app.inbox.address} is ever listed or opened, and it is opened read-only so nothing is marked
 * as read.
 */
@Service
public class InboxService {

    private static final int MAX_PAGE_SIZE = 50;

    private final ImapMailbox mailbox;

    public InboxService(ImapMailbox mailbox) {
        this.mailbox = mailbox;
    }

    public Page<InboxSummary> list(Mailbox box, int page, int size, boolean unreadOnly) {
        Pageable pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE));
        // The sent and system folders are created by the first mail filed in them.
        return mailbox.inFolderOr(folderName(box), Folder.READ_ONLY, Page.<InboxSummary>empty(pageable), folder -> {
            SearchTerm term = unreadOnly
                    ? new AndTerm(scope(box), new FlagTerm(new Flags(Flags.Flag.SEEN), false))
                    : scope(box);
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
                        recipients(message), message.getSubject(), receivedAt(message),
                        message.isSet(Flags.Flag.SEEN)));
            }
            return new PageImpl<>(summaries, pageable, found.length);
        });
    }

    public InboxMessage get(Mailbox box, long uid) {
        InboxMessage found = mailbox.inFolderOr(folderName(box), Folder.READ_ONLY, null, folder -> {
            Message message = ((UIDFolder) folder).getMessageByUID(uid);
            if (message == null || !message.match(scope(box))) {
                throw new ResourceNotFoundException("Mail not found");
            }
            InternetAddress from = sender(message);
            MailContent content = MailContent.of(message);
            return new InboxMessage(uid, name(from), email(from), recipients(message), message.getSubject(),
                    receivedAt(message), content.html(), content.text(), content.attachments());
        });
        if (found == null) {
            throw new ResourceNotFoundException("Mail not found");
        }
        return found;
    }

    private String folderName(Mailbox box) {
        return switch (box) {
            case SENT -> mailbox.properties().sentFolder();
            case SYSTEM -> mailbox.properties().systemFolder();
            case INBOX -> "INBOX";
        };
    }

    private SearchTerm scope(Mailbox box) {
        String address = mailbox.properties().address();
        return box != Mailbox.INBOX
                ? new FromStringTerm(address)
                : new OrTerm(new RecipientStringTerm(Message.RecipientType.TO, address),
                        new RecipientStringTerm(Message.RecipientType.CC, address));
    }

    private static String recipients(Message message) throws MessagingException {
        Address[] to = message.getRecipients(Message.RecipientType.TO);
        return to == null ? null : Arrays.stream(to)
                .map(a -> a instanceof InternetAddress internet ? internet.getAddress() : a.toString())
                .collect(Collectors.joining(", "));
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
}
