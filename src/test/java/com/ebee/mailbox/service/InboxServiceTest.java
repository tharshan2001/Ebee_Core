package com.ebee.mailbox.service;

import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.mailbox.config.InboxProperties;
import com.ebee.mailbox.dto.InboxMessage;
import com.ebee.mailbox.dto.InboxSummary;
import com.ebee.mailbox.enums.Mailbox;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.data.domain.Page;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InboxServiceTest {

    private static final String LOGIN = "owner@example.com";

    @RegisterExtension
    static final GreenMailExtension mail = new GreenMailExtension(ServerSetupTest.IMAP);

    private GreenMailUser user;
    private InboxService inbox;

    @BeforeEach
    void setUp() {
        user = mail.setUser(LOGIN, "secret");
        inbox = service("secret");
    }

    private InboxService service(String password) {
        return new InboxService(new ImapMailbox(new InboxProperties("127.0.0.1", mail.getImap().getPort(), false, LOGIN,
                password, "info@ebee.lk", "Sent Mail", "System", 30)));
    }

    private MimeMessage draft(String to, String subject) throws MessagingException {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom("Nimal Perera <nimal@example.com>");
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(to));
        message.setSubject(subject);
        return message;
    }

    private void deliver(String to, String subject) throws Exception {
        MimeMessage message = draft(to, subject);
        message.setText("Hello from " + subject);
        user.deliver(message);
    }

    @Test
    void listsOnlyMailForOurAddress_newestFirst_andPages() throws Exception {
        deliver("info@ebee.lk", "first");
        deliver("someone@private.example", "personal");
        deliver("info@ebee.lk", "second");
        deliver("info@ebee.lk", "third");

        Page<InboxSummary> page = inbox.list(Mailbox.INBOX, 0, 2, false);
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).extracting(InboxSummary::subject).containsExactly("third", "second");
        assertThat(page.getContent().get(0).fromName()).isEqualTo("Nimal Perera");
        assertThat(page.getContent().get(0).fromEmail()).isEqualTo("nimal@example.com");
        assertThat(inbox.list(Mailbox.INBOX, 1, 2, false).getContent()).extracting(InboxSummary::subject).containsExactly("first");
        assertThat(inbox.list(Mailbox.INBOX, 5, 2, false).getContent()).isEmpty();
    }

    @Test
    void opensMailWithHtmlTextAndAttachment_withoutMarkingItRead() throws Exception {
        MimeMessage message = draft("info@ebee.lk", "Quote");
        MimeBodyPart text = new MimeBodyPart();
        text.setText("plain words");
        MimeBodyPart html = new MimeBodyPart();
        html.setContent("<p>rich words</p>", "text/html; charset=utf-8");
        MimeBodyPart file = new MimeBodyPart();
        file.setText("a,b");
        file.setFileName("quote.csv");
        MimeMultipart body = new MimeMultipart("alternative");
        body.addBodyPart(text);
        body.addBodyPart(html);
        MimeBodyPart wrapped = new MimeBodyPart();
        wrapped.setContent(body);
        MimeMultipart mixed = new MimeMultipart("mixed");
        mixed.addBodyPart(wrapped);
        mixed.addBodyPart(file);
        message.setContent(mixed);
        message.saveChanges();
        user.deliver(message);

        InboxMessage opened = inbox.get(Mailbox.INBOX, inbox.list(Mailbox.INBOX, 0, 10, false).getContent().get(0).uid());

        assertThat(opened.html()).isEqualTo("<p>rich words</p>");
        assertThat(opened.text()).isEqualTo("plain words");
        assertThat(opened.attachments()).singleElement().satisfies(a -> assertThat(a.name()).isEqualTo("quote.csv"));
        assertThat(inbox.list(Mailbox.INBOX, 0, 10, false).getContent().get(0).read()).isFalse();
    }

    @Test
    void unreadOnly_leavesOutMailAlreadyRead() throws Exception {
        deliver("info@ebee.lk", "old");
        deliver("info@ebee.lk", "new");
        try (Store store = Session.getInstance(new Properties()).getStore("imap")) {
            store.connect("127.0.0.1", mail.getImap().getPort(), LOGIN, "secret");
            try (Folder folder = store.getFolder("INBOX")) {
                folder.open(Folder.READ_WRITE);
                folder.getMessage(1).setFlag(jakarta.mail.Flags.Flag.SEEN, true);
            }
        }

        assertThat(inbox.list(Mailbox.INBOX, 0, 10, true).getContent()).extracting(InboxSummary::subject).containsExactly("new");
        assertThat(inbox.list(Mailbox.INBOX, 0, 10, false).getTotalElements()).isEqualTo(2);
    }

    @Test
    void doesNotOpenMailSentToAnotherAddress() throws Exception {
        deliver("someone@private.example", "personal");
        long uid = uidOfFirstMail();

        assertThatThrownBy(() -> inbox.get(Mailbox.INBOX, uid)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void wrongPassword_givesAReadableError() {
        assertThatThrownBy(() -> service("nope").list(Mailbox.INBOX, 0, 10, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Couldn't open the mailbox");
    }

    @Test
    void withoutALogin_saysItIsNotSetUp() {
        InboxService unset = new InboxService(new ImapMailbox(new InboxProperties("127.0.0.1", 1, false, "", "", "info@ebee.lk", null, null, 0)));

        assertThatThrownBy(() -> unset.list(Mailbox.INBOX, 0, 10, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("not set up");
    }

    private long uidOfFirstMail() throws Exception {
        try (Store store = Session.getInstance(new Properties()).getStore("imap")) {
            store.connect("127.0.0.1", mail.getImap().getPort(), LOGIN, "secret");
            try (Folder folder = store.getFolder("INBOX")) {
                folder.open(Folder.READ_ONLY);
                return ((jakarta.mail.UIDFolder) folder).getUID(folder.getMessage(1));
            }
        }
    }
}
