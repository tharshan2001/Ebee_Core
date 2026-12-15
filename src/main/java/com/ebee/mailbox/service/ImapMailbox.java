package com.ebee.mailbox.service;

import com.ebee.mailbox.config.InboxProperties;
import jakarta.mail.Folder;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.Properties;

/** One short IMAP connection per piece of work, so nothing is kept open between requests. */
@Service
public class ImapMailbox {

    private static final Logger log = LoggerFactory.getLogger(ImapMailbox.class);
    private static final String TIMEOUT_MS = "15000";

    private final InboxProperties properties;

    public ImapMailbox(InboxProperties properties) {
        this.properties = properties;
    }

    public InboxProperties properties() {
        return properties;
    }

    public <T> T withStore(StoreWork<T> work) {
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
            return work.apply(store);
        } catch (MessagingException | IOException e) {
            log.warn("Could not use the mailbox: {}", e.getMessage());
            throw new IllegalStateException("Couldn't open the mailbox. Try again, or check its login in the server settings.");
        }
    }

    public <T> T inFolder(String name, int mode, FolderWork<T> work) {
        return inFolderOr(name, mode, null, work);
    }

    /** Like {@link #inFolder}, but gives {@code whenMissing} if the folder does not exist yet. */
    public <T> T inFolderOr(String name, int mode, T whenMissing, FolderWork<T> work) {
        return withStore(store -> {
            Folder folder = store.getFolder(name);
            if (!folder.exists()) {
                return whenMissing;
            }
            folder.open(mode);
            try {
                return work.apply(folder);
            } finally {
                folder.close();
            }
        });
    }

    @FunctionalInterface
    public interface StoreWork<T> {
        T apply(Store store) throws MessagingException, IOException;
    }

    @FunctionalInterface
    public interface FolderWork<T> {
        T apply(Folder folder) throws MessagingException, IOException;
    }
}
