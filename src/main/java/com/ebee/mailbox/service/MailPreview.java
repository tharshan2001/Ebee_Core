package com.ebee.mailbox.service;

import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.ContentType;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/** The first line or so of a mail, for the list. Reads only the start of the first text part, never attachments. */
final class MailPreview {

    static final int MAX_CHARS = 140;
    private static final int MAX_READ_BYTES = 4000;
    private static final int MAX_DEPTH = 6;
    private static final Pattern SKIPPED_BLOCKS = Pattern.compile("(?is)<(style|script|head)\\b.*?</\\1>");
    private static final Pattern TAGS = Pattern.compile("(?s)<[^>]*>");
    private static final Pattern SPACE = Pattern.compile("\\s+");

    private MailPreview() {
    }

    static String of(Part message) {
        try {
            String[] found = new String[2];
            find(message, found, 0);
            String text = found[0] != null ? found[0] : found[1] != null ? stripTags(found[1]) : "";
            String clean = SPACE.matcher(text).replaceAll(" ").strip();
            return clean.length() > MAX_CHARS ? clean.substring(0, MAX_CHARS).stripTrailing() + "…" : clean;
        } catch (MessagingException | IOException | RuntimeException e) {
            return "";
        }
    }

    /** found[0] is the start of the first plain text part, found[1] of the first HTML part. */
    private static void find(Part part, String[] found, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH || found[0] != null || Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition())) {
            return;
        }
        if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount() && found[0] == null; i++) {
                find(multipart.getBodyPart(i), found, depth + 1);
            }
        } else if (part.isMimeType("text/plain")) {
            found[0] = start(part);
        } else if (part.isMimeType("text/html") && found[1] == null) {
            found[1] = start(part);
        }
    }

    private static String start(Part part) throws MessagingException, IOException {
        try (InputStream in = part.getInputStream()) {
            return new String(in.readNBytes(MAX_READ_BYTES), charset(part));
        }
    }

    private static Charset charset(Part part) {
        try {
            String name = new ContentType(part.getContentType()).getParameter("charset");
            return name == null ? StandardCharsets.UTF_8 : Charset.forName(name);
        } catch (MessagingException | RuntimeException e) {
            return StandardCharsets.UTF_8;
        }
    }

    private static String stripTags(String html) {
        String text = TAGS.matcher(SKIPPED_BLOCKS.matcher(html).replaceAll(" ")).replaceAll(" ");
        return text.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
    }
}
