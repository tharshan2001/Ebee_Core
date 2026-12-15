package com.ebee.notification.template;

import com.ebee.notification.config.NotificationProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Service
public class NotificationTemplateService {

    private static final String TEMPLATE_PREFIX = "classpath:templates/notification/";
    private static final Set<String> SAFE_UNESCAPED_KEYS = Set.of("link", "buttonText");

    private static final Pattern UNFILLED = Pattern.compile("\\{\\{[A-Za-z0-9_.]+}}");

    private static final Pattern TITLE = Pattern.compile("<!--title:(.*?)-->", Pattern.DOTALL);
    private static final Pattern BANNER = Pattern.compile("<!--banner:(.*?)-->", Pattern.DOTALL);
    private static final Pattern PREVIEW = Pattern.compile("<!--preview:(.*?)-->", Pattern.DOTALL);

    private final ResourceLoader resourceLoader;
    private final NotificationProperties.Mail mail;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public NotificationTemplateService(ResourceLoader resourceLoader, NotificationProperties properties) {
        this.resourceLoader = resourceLoader;
        this.mail = properties.getMail();
    }

    /**
     * Resolve a template by replacing every {@code {{key}}} with the
     * corresponding entry from {@code placeholders}. Substitution values
     * are HTML-escaped via {@link HtmlUtils#htmlEscape(String)} so that
     * a malicious value like {@code <script>alert(1)</script>} cannot
     * break out of the surrounding HTML when the template is rendered
     * into an email. This is the only safe default for templates that
     * include user-controlled data; if a template needs to embed
     * pre-escaped HTML it should use a different placeholder convention
     * (e.g. {@code {{rawKey}}}) which this resolver does not provide.
     */
    public String resolve(String templateName, Map<String, String> placeholders) {
        String raw = loadWithCache(templateName);
        String resolved = raw;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            if (entry.getValue() == null) continue;
            String safe = HtmlUtils.htmlEscape(entry.getValue());
            // NOTE: String.replace is used for simplicity. For high-throughput template rendering, consider a proper template engine.
            resolved = resolved.replace("{{" + entry.getKey() + "}}", safe);
        }
        return blankUnfilled(templateName, resolved);
    }

    /**
     * Resolve a template for a specific {@link NotificationChannel}.
     * <p>Resolution order:</p>
     * <ol>
     *   <li>{@code {templateName}-{channel}.{ext}} (e.g. {@code order-created-customer-email.html})</li>
     *   <li>{@code {templateName}.html} (generic fallback, backward compat)</li>
     * </ol>
     * <p>Placeholder values are HTML-escaped for {@code EMAIL} channel
     * (unless the key is listed in {@code unescapedKeys}); {@code SMS}
     * values are substituted as-is (plain text).</p>
     */
    public String resolve(String templateName, NotificationChannel channel,
                          Map<String, String> placeholders, Set<String> unescapedKeys) {
        String channelSuffix = "-" + channel.name().toLowerCase();
        String ext = channel == NotificationChannel.EMAIL ? ".html" : ".txt";
        String channelFile = templateName + channelSuffix + ext;

        String content = loadWithCache(channelFile);
        if (content.isEmpty()) {
            String fallback = templateName + ".html";
            content = loadWithCache(fallback);
            if (content.isEmpty()) {
                log.warn("No template found for {} / channel={} (tried {} and {})",
                        templateName, channel, channelFile, fallback);
                return "";
            }
        }

        String resolved = content;
        Map<String, String> all = new java.util.HashMap<>(sharedValues());
        all.putAll(placeholders);
        for (Map.Entry<String, String> entry : all.entrySet()) {
            if (entry.getValue() == null) continue;
            String value;
            if (channel == NotificationChannel.EMAIL && !SAFE_UNESCAPED_KEYS.contains(entry.getKey()) && !unescapedKeys.contains(entry.getKey())
                    && !SHARED_KEYS.contains(entry.getKey())) {
                value = HtmlUtils.htmlEscape(entry.getValue());
            } else {
                value = entry.getValue();
            }
            // NOTE: String.replace is used for simplicity. For high-throughput template rendering, consider a proper template engine.
            resolved = resolved.replace("{{" + entry.getKey() + "}}", value);
        }
        if (channel == NotificationChannel.EMAIL && !resolved.contains("<html")) {
            resolved = wrap(resolved, all.get("preferencesUrl"));
        }
        return blankUnfilled(templateName, resolved);
    }

    private static final Set<String> SHARED_KEYS = Set.of("supportEmail", "supportPhone", "supportLine",
            "assetsUrl", "shopUrl", "agentUrl", "signInUrl", "address", "year");

    private Map<String, String> sharedValues() {
        Map<String, String> v = new java.util.HashMap<>();
        v.put("supportEmail", mail.getSupportEmail());
        String phone = mail.getSupportPhone();
        v.put("supportPhone", phone == null ? "" : phone);
        v.put("assetsUrl", mail.getAssetsBaseUrl());
        v.put("shopUrl", mail.getShopUrl());
        v.put("agentUrl", mail.getAgentUrl());
        v.put("signInUrl", mail.getSignInUrl());
        v.put("address", mail.getAddress());
        v.put("year", String.valueOf(java.time.Year.now().getValue()));
        return v;
    }

    /** Puts a short email body into the shared layout (logo, footer, dark mode). */
    private String wrap(String fragment, String preferencesUrl) {
        String layout = loadWithCache("email-layout.html");
        if (layout.isEmpty()) return fragment;
        String title = first(TITLE, fragment);
        String preview = first(PREVIEW, fragment);
        String banner = first(BANNER, fragment);
        String body = BANNER.matcher(TITLE.matcher(PREVIEW.matcher(fragment).replaceAll("")).replaceAll("")).replaceAll("");
        String out = layout.replace("{{banner}}", bannerHtml(banner)).replace("{{content}}", body)
                .replace("{{preheader}}", preview)
                .replace("{{pageTitle}}", title);
        for (Map.Entry<String, String> e : sharedValues().entrySet()) {
            out = out.replace("{{" + e.getKey() + "}}", e.getValue());
        }
        String prefs = preferencesUrl == null || preferencesUrl.isBlank() ? ""
                : "<a href=\"" + preferencesUrl + "\" style=\"color:#5f5f66;\">Choose what we send you</a><br>";
        out = out.replace("{{preferencesLine}}", prefs);
        String phone = mail.getSupportPhone();
        return out.replace("{{supportLine}}", phone == null || phone.isBlank() ? "" : " &nbsp;&middot;&nbsp; " + phone);
    }

    /** A picture band under the logo, or a thin honey line when the email has none. */
    private String bannerHtml(String kind) {
        if (kind.isEmpty()) {
            return "<tr><td class=\"band\" bgcolor=\"#FFEFB8\" style=\"background:#FFEFB8;height:8px;line-height:8px;font-size:0;\">&nbsp;</td></tr>";
        }
        String base = mail.getAssetsBaseUrl() + "/banner-" + kind;
        return "<tr><td class=\"band\" bgcolor=\"#FFEFB8\" style=\"background:#FFEFB8;font-size:0;line-height:0;\">"
                + "<img class=\"lt\" src=\"" + base + ".jpg\" alt=\"\" width=\"560\" style=\"display:block;width:100%;height:auto;border:0;\">"
                + "<img class=\"dk\" src=\"" + base + "-dark.jpg\" alt=\"\" width=\"560\" style=\"width:100%;height:auto;border:0;\">"
                + "</td></tr>";
    }

    private static String first(Pattern p, String text) {
        var m = p.matcher(text);
        return m.find() ? m.group(1).trim() : "";
    }

    /** A value that was never supplied must not reach a customer as a raw {{name}}. */
    private static String blankUnfilled(String templateName, String text) {
        if (!UNFILLED.matcher(text).find()) return text;
        log.warn("Template {} had unfilled placeholders; blanked", templateName);
        return UNFILLED.matcher(text).replaceAll("");
    }

    /**
     * Channel-aware resolve with no unescaped keys (all EMAIL values are
     * HTML-escaped, SMS values are plain text).
     */
    public String resolve(String templateName, NotificationChannel channel, Map<String, String> placeholders) {
        return resolve(templateName, channel, placeholders, Collections.emptySet());
    }

    private String loadWithCache(String fileName) {
        return cache.computeIfAbsent(fileName, this::loadTemplate);
    }

    private String loadTemplate(String fileName) {
        Resource resource = resourceLoader.getResource(TEMPLATE_PREFIX + fileName);
        if (!resource.exists()) {
            return "";
        }
        try {
            return resource.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.error("Failed to load notification template: {}", fileName, e);
            return "";
        }
    }
}
