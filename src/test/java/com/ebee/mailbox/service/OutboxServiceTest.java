package com.ebee.mailbox.service;

import com.ebee.mailbox.config.InboxProperties;
import com.ebee.mailbox.dto.InboxSummary;
import com.ebee.mailbox.dto.SendMailRequest;
import com.ebee.mailbox.dto.SendMailResult;
import com.ebee.mailbox.enums.Mailbox;
import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.util.ServerSetupTest;
import jakarta.mail.Message;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OutboxServiceTest {

    private static final String LOGIN = "owner@example.com";

    @RegisterExtension
    static final GreenMailExtension mail = new GreenMailExtension(ServerSetupTest.SMTP_IMAP);

    private GreenMailUser user;
    private OutboxService outbox;
    private InboxService inbox;

    @BeforeEach
    void setUp() {
        user = mail.setUser(LOGIN, "secret");
        outbox = outbox("secret");
        inbox = new InboxService(imap("secret"));
    }

    private ImapMailbox imap(String password) {
        return new ImapMailbox(new InboxProperties("127.0.0.1", mail.getImap().getPort(), false, LOGIN, password,
                "info@ebee.lk", "Sent Mail", "System", 30));
    }

    private OutboxService outbox(String password) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("127.0.0.1");
        sender.setPort(mail.getSmtp().getPort());
        ImapMailbox imap = imap(password);
        return new OutboxService(sender, imap, new SentMailArchive(imap));
    }

    private static SendMailRequest request(String to, String subject, Long replyTo) {
        return new SendMailRequest(to, subject, "Thank you for writing.", replyTo);
    }

    @Test
    void sendsFromOurAddress_andFilesACopyThatTheOutboxShows() throws Exception {
        SendMailResult result = outbox.send(request("kamal@example.com", "Delivery to Jaffna", null));

        assertThat(result.copySaved()).isTrue();
        MimeMessage delivered = deliveredTo("kamal@example.com");
        assertThat(((InternetAddress) delivered.getFrom()[0]).getAddress()).isEqualTo("info@ebee.lk");
        assertThat(delivered.getSubject()).isEqualTo("Delivery to Jaffna");

        var sent = inbox.list(Mailbox.SENT, 0, 10, false);
        assertThat(sent.getContent()).singleElement().satisfies(m -> {
            assertThat(m.subject()).isEqualTo("Delivery to Jaffna");
            assertThat(m.fromEmail()).isEqualTo("info@ebee.lk");
            assertThat(m.toEmails()).isEqualTo("kamal@example.com");
        });
        assertThat(inbox.get(Mailbox.SENT, sent.getContent().get(0).uid()).text()).contains("Thank you for writing.");
        assertThat(inbox.list(Mailbox.INBOX, 0, 10, false).getTotalElements()).isZero();
    }

    @Test
    void aReplyKeepsTheConversationTogether() throws Exception {
        MimeMessage original = new MimeMessage(Session.getInstance(new Properties()));
        original.setFrom("Kamal <kamal@example.com>");
        original.setRecipient(Message.RecipientType.TO, new InternetAddress("info@ebee.lk"));
        original.setSubject("Do you deliver to Jaffna?");
        original.setText("Hello");
        original.saveChanges();
        original.setHeader("Message-ID", "<original-1@example.com>");
        user.deliver(original);
        InboxSummary asked = inbox.list(Mailbox.INBOX, 0, 10, false).getContent().get(0);

        outbox.send(request("kamal@example.com", "Re: Do you deliver to Jaffna?", asked.uid()));

        MimeMessage reply = deliveredTo("kamal@example.com");
        assertThat(reply.getHeader("In-Reply-To")).containsExactly("<original-1@example.com>");
        assertThat(reply.getHeader("References")).containsExactly("<original-1@example.com>");
    }

    @Test
    void refusesAnythingThatCouldInjectAHeaderOrIsNotAnAddress() {
        assertThatThrownBy(() -> outbox.send(request("kamal@example.com", "Hi\nBcc: spy@example.com", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> outbox.send(request("not an address", "Hi", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> outbox.send(request("a@x.com,b@x.com,c@x.com,d@x.com,e@x.com,f@x.com", "Hi", null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(mail.getReceivedMessages()).isEmpty();
    }

    @Test
    void mailStillGoesOutWhenItsCopyCannotBeSaved() throws Exception {
        SendMailResult result = outbox("wrong-password").send(request("kamal@example.com", "Hello", null));

        assertThat(result.copySaved()).isFalse();
        assertThat(deliveredTo("kamal@example.com").getSubject()).isEqualTo("Hello");
    }

    /** What the relay handed to this recipient's own inbox, apart from the copy filed under Sent Mail. */
    private static MimeMessage deliveredTo(String address) throws Exception {
        var recipient = mail.getUserManager().getUserByEmail(address);
        var messages = mail.getManagers().getImapHostManager().getInbox(recipient).getMessages();
        assertThat(messages).hasSize(1);
        return messages.get(0).getMimeMessage();
    }
}
