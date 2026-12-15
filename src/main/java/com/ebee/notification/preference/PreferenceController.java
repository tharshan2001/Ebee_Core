package com.ebee.notification.preference;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

/**
 * "Choose what we send you". Public on purpose: the signed token in the link names one person and is
 * the authorisation (see SecurityConfig). Nothing here shows more than that person's own switches.
 */
@RestController
@RequestMapping("/api/preferences/{token}")
public class PreferenceController {

    /** One switch change from the page. */
    public record Change(String category, String channel, boolean on) { }

    private final PreferenceLinks links;
    private final PreferenceService preferences;

    public PreferenceController(PreferenceLinks links, PreferenceService preferences) {
        this.links = links;
        this.preferences = preferences;
    }

    @GetMapping(produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> page(@PathVariable String token) {
        try {
            PreferenceLinks.Subject who = links.parse(token);
            return html(200, PreferencePage.render(token, preferences.contact(who.owner(), who.id()),
                    preferences.settings(who.owner(), who.id())));
        } catch (IllegalArgumentException e) {
            return html(400, PreferencePage.message(HtmlUtils.htmlEscape(e.getMessage()), ""));
        }
    }

    @PostMapping(value = "/set", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> set(@PathVariable String token, @RequestBody Change change) {
        PreferenceLinks.Subject who = links.parse(token);
        preferences.set(who.owner(), who.id(), PreferenceCategory.valueOf(change.category()),
                PreferenceService.Channel.valueOf(change.channel()), change.on());
        return ResponseEntity.noContent().build();
    }

    /** The link in an offer email. Opening it stops offers at once; the page offers Undo and more choices. */
    @GetMapping(value = "/stop-offers", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> stopOffersPage(@PathVariable String token) {
        return stopOffers(token);
    }

    /** The one-click Unsubscribe button some mail apps show (RFC 8058). */
    @PostMapping(value = "/stop-offers", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> stopOffersPost(@PathVariable String token) {
        return stopOffers(token);
    }

    private ResponseEntity<String> stopOffers(String token) {
        try {
            PreferenceLinks.Subject who = links.parse(token);
            preferences.stopOffers(who.owner(), who.id());
            PreferenceCategory offers = PreferenceCategory.offersFor(who.owner()).orElseThrow();
            return html(200, PreferencePage.stopped(token, offers.name()));
        } catch (IllegalArgumentException e) {
            return html(400, PreferencePage.message(HtmlUtils.htmlEscape(e.getMessage()), ""));
        }
    }

    private static ResponseEntity<String> html(int status, String body) {
        return ResponseEntity.status(status).contentType(MediaType.TEXT_HTML).body(body);
    }
}
