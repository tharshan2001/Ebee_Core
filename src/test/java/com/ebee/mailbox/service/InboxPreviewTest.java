package com.ebee.mailbox.service;

import com.ebee.mailbox.config.InboxProperties;
import com.ebee.mailbox.enums.Mailbox;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InboxPreviewTest {

    @RegisterExtension
    static final GreenMailExtension mail = new GreenMailExtension(ServerSetupTest.IMAP);

    private GreenMailUser user;
    private InboxService inbox;

    @BeforeEach
    void setUp() {
        user = mail.setUser("owner@example.com", "secret");
        inbox = new InboxService(new ImapMailbox(new InboxProperties("127.0.0.1", mail.getImap().getPort(), false,
                "owner@example.com", "secret", "info@ebee.lk", "Sent Mail", "System", 30)));
    }

    private MimeMessage base(String to, String subject) throws Exception {
        MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));
        message.setFrom(new InternetAddress("kamal@example.com"));
        message.setRecipients(Message.RecipientType.TO, to);
        message.setSubject(subject);
        return message;
    }

    private long deliver(MimeMessage message) throws Exception {
        message.saveChanges();
        user.deliver(message);
        String subject = message.getSubject();
        return inbox.list(Mailbox.INBOX, 0, 50, false).getContent().stream()
                .filter(m -> m.subject().equals(subject)).findFirst().orElseThrow().uid();
    }

    @Test
    void showsTheStartOfPlainTextAndCutsLongMail() throws Exception {
        MimeMessage plain = base("info@ebee.lk", "plain");
        plain.setText("Hello,\n\n   can you deliver   honey to Jaffna next week? " + "word ".repeat(80));
        long uid = deliver(plain);

        String preview = inbox.previews(Mailbox.INBOX, List.of(uid)).get(uid);

        assertThat(preview).startsWith("Hello, can you deliver honey to Jaffna next week?").hasSizeLessThanOrEqualTo(141).endsWith("…");
    }

    @Test
    void stripsHtmlAndSkipsStyles() throws Exception {
        MimeMessage html = base("info@ebee.lk", "html");
        html.setContent("<html><head><style>p{color:red}</style></head><body><h1>Price list</h1><p>Honey &amp; jaggery</p></body></html>",
                "text/html; charset=UTF-8");
        long uid = deliver(html);

        assertThat(inbox.previews(Mailbox.INBOX, List.of(uid)).get(uid)).isEqualTo("Price list Honey & jaggery");
    }

    @Test
    void readsTheTextBeforeAnAttachment() throws Exception {
        MimeMessage withFile = base("info@ebee.lk", "with file");
        MimeBodyPart text = new MimeBodyPart();
        text.setText("See the attached price list.");
        MimeBodyPart file = new MimeBodyPart();
        file.setContent("%PDF-1.4 binary", "application/pdf");
        file.setFileName("prices.pdf");
        file.setDisposition("attachment");
        MimeMultipart parts = new MimeMultipart();
        parts.addBodyPart(text);
        parts.addBodyPart(file);
        withFile.setContent(parts);
        long uid = deliver(withFile);

        assertThat(inbox.previews(Mailbox.INBOX, List.of(uid)).get(uid)).isEqualTo("See the attached price list.");
    }

    @Test
    void leavesOutMailThatIsNotAddressedToUs() throws Exception {
        MimeMessage ours = base("info@ebee.lk", "ours");
        ours.setText("For us");
        long ourUid = deliver(ours);
        MimeMessage private_ = base("someone@else.com", "private");
        private_.setText("Not for us");
        private_.saveChanges();
        user.deliver(private_);

        Map<Long, String> previews = inbox.previews(Mailbox.INBOX, List.of(ourUid, ourUid + 1, 9999L));

        assertThat(previews).containsOnlyKeys(ourUid).containsEntry(ourUid, "For us");
    }

    @Test
    void refusesNoUidsOrTooMany() {
        assertThatThrownBy(() -> inbox.previews(Mailbox.INBOX, List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> inbox.previews(Mailbox.INBOX, java.util.stream.LongStream.rangeClosed(1, 51).boxed().toList()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aBoxThatDoesNotExistYetHasNoPreviews() {
        assertThat(inbox.previews(Mailbox.SYSTEM, List.of(1L))).isEmpty();
    }
}
