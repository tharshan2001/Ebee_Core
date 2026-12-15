package com.ebee.mailbox.service;

import com.ebee.mailbox.config.InboxProperties;
import com.ebee.mailbox.enums.Mailbox;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Date;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class SentMailArchiveTest {

    @RegisterExtension
    static final GreenMailExtension mail = new GreenMailExtension(ServerSetupTest.IMAP);

    private InboxService inbox;
    private SentMailArchive archive;

    @BeforeEach
    void setUp() {
        mail.setUser("owner@example.com", "secret");
        ImapMailbox imap = new ImapMailbox(new InboxProperties("127.0.0.1", mail.getImap().getPort(), false,
                "owner@example.com", "secret", "info@ebee.lk", "Sent Mail", "System", 30));
        inbox = new InboxService(imap);
        archive = new SentMailArchive(imap);
    }

    private static MimeMessage mail(String subject, String body) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("info@ebee.lk"));
        message.setRecipients(Message.RecipientType.TO, "customer@example.com");
        message.setSubject(subject);
        message.setText(body);
        message.setSentDate(new Date());
        message.saveChanges();
        return message;
    }

    @Test
    void systemMailGoesToItsOwnFolder_notSentMail() throws Exception {
        assertThat(archive.save(mail("Your order is confirmed", "Order 1001 is on its way."))).isTrue();

        var system = inbox.list(Mailbox.SYSTEM, 0, 10, false);
        assertThat(system.getContent()).singleElement().satisfies(m -> assertThat(m.subject()).isEqualTo("Your order is confirmed"));
        assertThat(inbox.get(Mailbox.SYSTEM, system.getContent().get(0).uid()).text()).contains("Order 1001");
        assertThat(inbox.list(Mailbox.SENT, 0, 10, false).getTotalElements()).isZero();
    }

    @Test
    void signInCodesAreHiddenInTheCopy() throws Exception {
        archive.save(mail("Ebee code for sign in", "Your Ebee code for sign in is 482913"));

        var listed = inbox.list(Mailbox.SYSTEM, 0, 10, false).getContent().get(0);
        String text = inbox.get(Mailbox.SYSTEM, listed.uid()).text();
        assertThat(text).doesNotContain("482913").contains("hidden");
        assertThat(listed.subject()).isEqualTo("Ebee code for sign in");
    }

    @Test
    void adminMailStaysWholeUnderSentMail() throws Exception {
        archive.saveSent(mail("Password help", "Reply with your shop name."));

        var sent = inbox.list(Mailbox.SENT, 0, 10, false).getContent().get(0);
        assertThat(inbox.get(Mailbox.SENT, sent.uid()).text()).contains("shop name");
        assertThat(inbox.list(Mailbox.SYSTEM, 0, 10, false).getTotalElements()).isZero();
    }

    @Test
    void doesNothingWhenNoMailboxIsSetUp() throws Exception {
        SentMailArchive unset = new SentMailArchive(new ImapMailbox(
                new InboxProperties("127.0.0.1", 1, false, "", "", "info@ebee.lk", null, null, 0)));

        assertThat(unset.save(mail("Hello", "Hi"))).isFalse();
    }
}
