package com.ebee.reminder.controller;

import com.ebee.reminder.service.ReminderActionLinks;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.security.SecureRandom;
import java.util.HexFormat;

/** The page a person lands on after tapping Snooze or Mark as done in a reminder message. */
@RestController
@RequestMapping("/api/reminder-actions")
public class ReminderActionController {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CSP = "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'";
    private static final String HEAD = "<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"UTF-8\">"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\"><title>Ebee</title></head>"
            + "<body style=\"margin:0;font-family:-apple-system,Segoe UI,Roboto,Arial,sans-serif;background:#F2F3F5;\">"
            + "<div style=\"max-width:420px;margin:15vh auto;background:#fff;border-radius:16px;padding:28px;"
            + "border-top:8px solid #FFC107;\">";
    private static final String FOOT = "</div></body></html>";

    private final ReminderActionLinks links;

    public ReminderActionController(ReminderActionLinks links) {
        this.links = links;
    }

    /**
     * Opening the link changes nothing by itself: mail scanners open every link they see. The page posts
     * itself back, so it is still one tap for a person; the button is there if scripts are off.
     */
    @GetMapping(value = "/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> open(@PathVariable String token) {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        String nonce = HexFormat.of().formatHex(bytes);
        String html = HEAD + "<form id=\"f\" method=\"post\"><button style=\"font-size:18px;padding:14px 20px;border:0;"
                + "border-radius:12px;background:#FFC107;color:#1C1C1E;width:100%;\">Continue</button></form>"
                + "<script nonce=\"" + nonce + "\">document.getElementById('f').submit()</script>" + FOOT;
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
                .header("Content-Security-Policy", CSP + "; script-src 'nonce-" + nonce + "'").body(html);
    }

    // Public on purpose: the signed token in the link is the authorisation (see SecurityConfig).
    @PostMapping(value = "/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> act(@PathVariable String token) {
        try {
            ReminderActionLinks.Outcome o = links.perform(token);
            String text = o.action() == ReminderActionLinks.Action.DONE
                    ? "Done. “" + o.title() + "” is marked as complete."
                    : "Snoozed for " + o.minutes() + " minutes. We’ll remind you about “" + o.title() + "” again.";
            return page(200, text);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return page(400, e.getMessage());
        } catch (RuntimeException e) {
            return page(404, "We couldn’t find that reminder.");
        }
    }

    private static ResponseEntity<String> page(int status, String message) {
        String html = HEAD + "<p style=\"font-size:18px;line-height:26px;color:#1C1C1E;margin:0;\">"
                + HtmlUtils.htmlEscape(message) + "</p>" + FOOT;
        return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML)
                .header("Content-Security-Policy", CSP).body(html);
    }
}
