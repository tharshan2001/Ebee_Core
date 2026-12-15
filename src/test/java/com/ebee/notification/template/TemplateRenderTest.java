package com.ebee.notification.template;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Renders every real template with sample data and checks what a person would receive. */
class TemplateRenderTest {

    private static final Path DIR = Path.of("src/main/resources/templates/notification");
    private static final Pattern KEY = Pattern.compile("\\{\\{([A-Za-z0-9_]+)}}");
    private static final Pattern HREF = Pattern.compile("href=\"([^\"]*)\"");
    private static final Pattern SAFE_LINK = Pattern.compile(
            "https://(ebee\\.lk|buy\\.ebee\\.lk|agent\\.ebee\\.lk|admin\\.ebee\\.lk)(/.*)?|mailto:info@ebee\\.lk");

    private static final Map<String, String> SAMPLE = Map.ofEntries(
            Map.entry("otp", "482913"), Map.entry("purpose", "password reset"),
            Map.entry("firstName", "Saman"), Map.entry("agentName", "Ruwan"), Map.entry("driverName", "Chamara"),
            Map.entry("orderNumber", "ORD-1042"), Map.entry("customerName", "Saman"),
            Map.entry("totalAmount", "4,350"), Map.entry("commissionAmount", "218"),
            Map.entry("statusLabel", "Delivered"), Map.entry("productName", "Honey 500g"),
            Map.entry("currentQty", "12"), Map.entry("loginTime", "Dec 15, 9:42 AM"),
            Map.entry("changeTime", "Dec 15, 9:42 AM"), Map.entry("title", "Pay supplier"),
            Map.entry("district", "Kandy"), Map.entry("agentCode", "AG-0231"),
            Map.entry("device", "Chrome on Windows"), Map.entry("doneUrl", "https://ebee.lk/api/x"), Map.entry("snoozeUrl", "https://ebee.lk/api/x"), Map.entry("reminderTimeSuffix", " at 3:00 PM"));

    private static final java.util.Set<String> SHARED = java.util.Set.of(
            "supportEmail", "supportPhone", "assetsUrl", "shopUrl", "agentUrl", "signInUrl", "address", "year");

    private final NotificationTemplateService service = new NotificationTemplateService(new DefaultResourceLoader(), new com.ebee.notification.config.NotificationProperties());

    private static List<String> names(String suffix) throws IOException {
        try (Stream<Path> files = Files.list(DIR)) {
            return files.map(f -> f.getFileName().toString())
                    .filter(n -> n.endsWith(suffix) && !n.startsWith("test-"))
                    .map(n -> n.substring(0, n.length() - suffix.length())).sorted().toList();
        }
    }

    private static Map<String, String> sampleFor(String raw) {
        Map<String, String> values = new HashMap<>();
        Matcher m = KEY.matcher(raw);
        while (m.find()) {
            if (!SHARED.contains(m.group(1))) values.put(m.group(1), SAMPLE.getOrDefault(m.group(1), "Sample"));
        }
        return values;
    }

    @Test
    void everyEmailRendersCleanlyInTheSharedLayout() throws IOException {
        for (String name : names("-email.html")) {
            String raw = Files.readString(DIR.resolve(name + "-email.html"));
            String html = service.resolve(name, NotificationChannel.EMAIL, sampleFor(raw), java.util.Set.of(
                    "itemSummaryHtml", "savingsBlock", "commissionBlock", "savingsContext", "messageBlock", "addressBlock"));
            assertThat(html).as(name).doesNotContain("{{").contains("eBee.lk").contains("info@ebee.lk")
                    .doesNotContain("<!--title").doesNotContain("assword:");
            Matcher links = HREF.matcher(html);
            while (links.find()) {
                assertThat(links.group(1)).as(name + " link").matches(SAFE_LINK);
            }
        }
    }

    @Test
    void everySmsIsShortAndComplete() throws IOException {
        for (String name : names("-sms.txt")) {
            String raw = Files.readString(DIR.resolve(name + "-sms.txt"));
            String sms = service.resolve(name, NotificationChannel.SMS, sampleFor(raw)).trim();
            assertThat(sms).as(name).doesNotContain("{{").doesNotContain("Ebee:");
            assertThat(sms.length()).as(name + ": " + sms).isLessThanOrEqualTo(100);
        }
    }

    @Test
    void otpSmsKeepsTheAutoFillLine() {
        String sms = service.resolve("otp", NotificationChannel.SMS, Map.of("otp", "482913"));
        assertThat(sms).contains("482913 is your Ebee code").contains("@ebee.lk #482913");
    }

    @Test
    void everyBannerAndLogoImageExists() throws IOException {
        Pattern banner = Pattern.compile("<!--banner:(.*?)-->");
        for (String name : names("-email.html")) {
            Matcher m = banner.matcher(Files.readString(DIR.resolve(name + "-email.html")));
            if (m.find()) {
                assertThat(Path.of("src/main/resources/mail-assets/banner-" + m.group(1) + ".jpg")).as(name).exists();
                assertThat(Path.of("src/main/resources/mail-assets/banner-" + m.group(1) + "-dark.jpg")).as(name).exists();
            }
        }
        assertThat(Path.of("src/main/resources/mail-assets/logo.jpg")).exists();
        assertThat(Path.of("src/main/resources/mail-assets/logo-on-dark.jpg")).exists();
    }
}
