package com.ebee.notification.sender.email;

import com.ebee.notification.model.EmailRequest;
import com.ebee.notification.model.NotificationResult;
import com.ebee.notification.sender.EmailSender;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

@Slf4j
@Service
public class SpringEmailSender implements EmailSender {

    private final JavaMailSender mailSender;
    private final SentMailCopier archive;
    private final String from;

    public SpringEmailSender(JavaMailSender mailSender, SentMailCopier archive, @Value("${spring.mail.from:}") String from) {
        this.mailSender = mailSender;
        this.archive = archive;
        this.from = from;
    }

    @Override
    public NotificationResult send(EmailRequest request) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");

            if (StringUtils.hasText(from)) {
                helper.setFrom(from);
            }
            helper.setTo(request.getTo());
            helper.setSubject(request.getSubject());

            if (request.isHtml()) {
                helper.setText(request.getBody(), true);
            } else {
                helper.setText(request.getBody(), false);
            }

            if (request.getCc() != null) {
                helper.setCc(request.getCc().toArray(new String[0]));
            }
            if (request.getBcc() != null) {
                helper.setBcc(request.getBcc().toArray(new String[0]));
            }

            if (StringUtils.hasText(request.getListUnsubscribe())) {
                message.addHeader("List-Unsubscribe", "<" + request.getListUnsubscribe() + ">");
                message.addHeader("List-Unsubscribe-Post", "List-Unsubscribe=One-Click");
            }

            mailSender.send(message);
            // Mail sent through the relay is not filed anywhere by itself; keep a copy so the admin Outbox shows it.
            archive.save(message);

            log.info("Email sent successfully to: {}", request.getTo());
            return NotificationResult.builder()
                    .success(true)
                    .message("Email sent successfully")
                    .channel("EMAIL")
                    .build();

        } catch (MessagingException | MailException e) {
            log.warn("Failed to send email to: {} - {}", request.getTo(), e.getMessage());
            return NotificationResult.builder()
                    .success(false)
                    .message("Failed to send email: " + e.getMessage())
                    .channel("EMAIL")
                    .build();
        }
    }
}
