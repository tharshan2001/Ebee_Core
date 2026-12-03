package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantAskRequest;
import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.AssistantSuggestion;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

/** Mr. Buzz as a guide: finds pages and explains workflows. It never changes anything. */
@Service
public class AssistantService {

    static final List<String> STARTERS = List.of(
            "guide-place-order", "guide-assign-trip", "guide-customer-payment",
            "guide-commissions", "guide-purchase", "guide-close-month");

    private static final int CHOICE_COUNT = 3;
    /** A best match this far ahead of the next one is taken as the answer. */
    private static final int CLEAR_LEAD = 3;

    /** A request to do something, as opposed to a question about how. */
    private static final Pattern COMMAND = Pattern.compile(
            "^\\s*(please\\s+)?(pay|create|add|make|place|record|delete|remove|cancel|approve|reject|close|send|"
                    + "assign|receive|transfer|adjust|refund|update|change|prepare)\\b",
            Pattern.CASE_INSENSITIVE);

    private final AssistantCatalog catalog;
    private final AssistantMatcher matcher;
    private final AssistantProperties properties;
    private final SecurityService securityService;

    public AssistantService(AssistantCatalog catalog, AssistantMatcher matcher,
                            AssistantProperties properties, SecurityService securityService) {
        this.catalog = catalog;
        this.matcher = matcher;
        this.properties = properties;
        this.securityService = securityService;
    }

    public AssistantHomeResponse home() {
        if (!properties.enabled()) {
            return new AssistantHomeResponse(false, List.of());
        }
        return new AssistantHomeResponse(true, suggest(STARTERS));
    }

    public AssistantReply ask(AssistantAskRequest request) {
        if (!properties.enabled()) {
            throw new IllegalStateException("Mr. Buzz is switched off.");
        }
        if (request.id() != null && !request.id().isBlank()) {
            CatalogEntry entry = catalog.find(request.id())
                    .filter(this::visible)
                    .orElseThrow(() -> new ResourceNotFoundException("That suggestion is no longer available."));
            return answer(entry, null);
        }
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("Type a question first.");
        }
        return reply(request.text().strip());
    }

    private AssistantReply reply(String text) {
        List<AssistantMatcher.Match> matches = matcher.rank(text,
                catalog.all().stream().filter(this::visible).toList());
        if (matches.isEmpty()) {
            return new AssistantReply(AssistantReply.Kind.UNKNOWN, null,
                    "I don't know that one yet. I can find pages and explain how things are done. Try one of these:",
                    List.of(), null, null, suggest(STARTERS));
        }
        boolean clear = matches.size() == 1
                || matches.get(0).score() - matches.get(1).score() >= CLEAR_LEAD;
        if (!clear) {
            List<String> ids = matches.stream().limit(CHOICE_COUNT).map(m -> m.entry().id()).toList();
            return new AssistantReply(AssistantReply.Kind.CHOICES, null, "Which of these do you mean?",
                    List.of(), null, null, suggest(ids));
        }
        String notice = COMMAND.matcher(text).find()
                ? "I can't do that for you yet, but here is where it's done."
                : null;
        return answer(matches.get(0).entry(), notice);
    }

    private AssistantReply answer(CatalogEntry entry, String notice) {
        boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
        String text = notice == null ? entry.summary() : notice + " " + entry.summary();
        String linkLabel = guide ? "Take me there" : "Open " + entry.title();
        return new AssistantReply(
                guide ? AssistantReply.Kind.GUIDE : AssistantReply.Kind.PAGE,
                entry.title(), text, entry.steps(), entry.note(),
                new AssistantReply.Link(linkLabel, entry.route()),
                suggest(entry.related()));
    }

    private List<AssistantSuggestion> suggest(List<String> ids) {
        return ids.stream()
                .map(id -> catalog.find(id).orElse(null))
                .filter(Objects::nonNull)
                .filter(this::visible)
                .map(e -> new AssistantSuggestion(e.id(), e.title()))
                .toList();
    }

    private boolean visible(CatalogEntry entry) {
        return entry.audience().allows(securityService.isSuperAdmin());
    }
}
