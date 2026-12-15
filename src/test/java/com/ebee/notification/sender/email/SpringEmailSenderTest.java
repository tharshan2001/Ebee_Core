package com.ebee.notification.sender.email;

import com.ebee.notification.model.EmailRequest;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSender;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpringEmailSenderTest {

    private final JavaMailSender mailSender = mock(JavaMailSender.class);
    private final SentMailCopier archive = mock(SentMailCopier.class);
    private final MimeMessage message = new MimeMessage(Session.getInstance(new Properties()));

    private void send(String from) {
        when(mailSender.createMimeMessage()).thenReturn(message);
        SpringEmailSender sender = new SpringEmailSender(mailSender, archive, from);
        assertThat(sender.send(EmailRequest.builder()
                .to("customer@example.com").subject("Code").body("1234").build()).isSuccess()).isTrue();
        verify(mailSender).send(message);
        verify(archive).save(message);
    }

    @Test
    void usesTheConfiguredSenderAddress() throws Exception {
        send("info@ebee.lk");

        assertThat(message.getFrom()).extracting(Object::toString).containsExactly("info@ebee.lk");
    }

    @Test
    void leavesTheSenderToTheMailServerWhenNoneIsConfigured() throws Exception {
        send("");

        assertThat(message.getHeader("From")).isNull();
    }
}
