package com.ebee.mailbox.service;

import com.ebee.mailbox.dto.InboxAttachment;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.internet.MimeUtility;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The readable parts of one mail: its HTML, its plain text and the names of its attached files. */
class MailContent {

    private static final int MAX_BODY_CHARS = 500_000;
    private static final int MAX_INLINE_IMAGE_BYTES = 1_000_000;
    private static final int MAX_DEPTH = 10;

    private String html;
    private String text;
    private final List<InboxAttachment> attachments = new ArrayList<>();
    private final Map<String, String> inlineImages = new LinkedHashMap<>();

    static MailContent of(Part message) throws MessagingException, IOException {
        MailContent content = new MailContent();
        content.read(message, 0);
        return content;
    }

    private void read(Part part, int depth) throws MessagingException, IOException {
        if (depth > MAX_DEPTH) {
            return;
        }
        String[] contentId = part.getHeader("Content-ID");
        if (contentId != null && part.isMimeType("image/*") && addInlineImage(part, contentId[0])) {
            return;
        }
        if (Part.ATTACHMENT.equalsIgnoreCase(part.getDisposition()) || part.getFileName() != null) {
            String name = part.getFileName() == null ? "attachment" : MimeUtility.decodeText(part.getFileName());
            String type = part.getContentType().split(";")[0].trim().toLowerCase();
            attachments.add(new InboxAttachment(name, type, part.getSize()));
        } else if (part.isMimeType("multipart/*")) {
            Multipart multipart = (Multipart) part.getContent();
            for (int i = 0; i < multipart.getCount(); i++) {
                read(multipart.getBodyPart(i), depth + 1);
            }
        } else if (part.isMimeType("text/html") && html == null) {
            html = body(part);
        } else if (part.isMimeType("text/plain") && text == null) {
            text = body(part);
        }
    }

    private boolean addInlineImage(Part part, String contentId) throws MessagingException, IOException {
        try (InputStream in = part.getInputStream()) {
            byte[] bytes = in.readNBytes(MAX_INLINE_IMAGE_BYTES + 1);
            if (bytes.length > MAX_INLINE_IMAGE_BYTES) {
                return false;
            }
            String type = part.getContentType().split(";")[0].trim().toLowerCase();
            inlineImages.put("cid:" + contentId.replaceAll("[<>]", ""),
                    "data:" + type + ";base64," + Base64.getEncoder().encodeToString(bytes));
            return true;
        }
    }

    private static String body(Part part) throws MessagingException, IOException {
        String body;
        try {
            body = String.valueOf(part.getContent());
        } catch (java.io.UnsupportedEncodingException e) {
            try (InputStream in = part.getInputStream()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
        return body.length() > MAX_BODY_CHARS ? body.substring(0, MAX_BODY_CHARS) : body;
    }

    String html() {
        if (html == null) {
            return null;
        }
        String result = html;
        for (Map.Entry<String, String> image : inlineImages.entrySet()) {
            result = result.replace(image.getKey(), image.getValue());
        }
        return result;
    }

    String text() {
        return text;
    }

    List<InboxAttachment> attachments() {
        return attachments;
    }
}
