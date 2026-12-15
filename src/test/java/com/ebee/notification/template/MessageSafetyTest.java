package com.ebee.notification.template;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class MessageSafetyTest {

    private static final Path TEMPLATES = Path.of("src/main/resources/templates/notification");

    private final NotificationTemplateService service = new NotificationTemplateService(new DefaultResourceLoader(), new com.ebee.notification.config.NotificationProperties());

    private static List<Path> templates() throws IOException {
        try (Stream<Path> files = Files.list(TEMPLATES)) {
            return files.toList();
        }
    }

    @Test
    void noTemplateAsksForOrSendsAPassword() throws IOException {
        for (Path file : templates()) {
            assertThat(Files.readString(file)).as(file.toString()).doesNotContain("{{password}}");
        }
    }

    @Test
    void noTemplateCarriesInventedSupportDetails() throws IOException {
        for (Path file : templates()) {
            assertThat(Files.readString(file)).as(file.toString())
                    .doesNotContain("support@ebee.com")
                    .doesNotContain("234 5678");
        }
    }

    @Test
    void welcomeMessagesPointToForgotPassword() {
        for (String name : List.of("user-welcome", "agent-welcome", "driver-welcome")) {
            String sms = service.resolve(name, NotificationChannel.SMS,
                    Map.of("firstName", "Nimal", "email", "n@example.com", "agentCode", "AG-1"));
            assertThat(sms).as(name).contains("Forgot password").doesNotContain("Password:");
        }
    }

    @Test
    void aMissingValueIsBlankedNotShownAsAPlaceholder() {
        String sms = service.resolve("order-cancelled-customer", NotificationChannel.SMS, Map.of());
        assertThat(sms).doesNotContain("{{");
    }
}
