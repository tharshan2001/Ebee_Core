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
import java.util.Optional;

/** Mr. Buzz as a guide: finds pages and explains workflows. It never changes anything and reads no business data. */
@Service
public class AssistantService {

    static final List<String> STARTERS = List.of(
            "guide-place-order", "guide-assign-trip", "guide-customer-payment",
            "guide-commissions", "guide-purchase", "guide-close-month");

    private static final int RETRIEVED = 4;

    private final AssistantCatalog catalog;
    private final KnowledgeIndex index;
    private final AnswerWriter answerWriter;
    private final AssistantProperties properties;
    private final SecurityService securityService;

    public AssistantService(AssistantCatalog catalog, KnowledgeIndex index, AnswerWriter answerWriter,
                            AssistantProperties properties, SecurityService securityService) {
        this.catalog = catalog;
        this.index = index;
        this.answerWriter = answerWriter;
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
            return show(entry, Optional.empty(), entry.related());
        }
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("Type a question first.");
        }
        return retrieveAndAnswer(request.text().strip());
    }

    /** RAG: find the closest pages and guides, then have the model answer from the best one. */
    private AssistantReply retrieveAndAnswer(String question) {
        if (!index.available()) {
            return nothing("Search isn't set up on this server yet. You can still pick a topic:");
        }
        List<KnowledgeIndex.Hit> hits = index.search(question, this::visible, RETRIEVED);
        if (hits.isEmpty()) {
            return nothing("I don't know that one yet. I can find pages and explain how things are done. Try one of these:");
        }
        CatalogEntry best = preferred(hits);
        List<String> others = hits.stream().map(hit -> hit.entry().id()).filter(id -> !id.equals(best.id())).toList();
        return show(best, answerWriter.answer(question, best), others);
    }

    /** When a page ranks first but its own guide was also retrieved, the guide is shown: it explains and links. */
    private static CatalogEntry preferred(List<KnowledgeIndex.Hit> hits) {
        CatalogEntry top = hits.get(0).entry();
        return hits.stream()
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.GUIDE && top.related().contains(entry.id()))
                .findFirst()
                .orElse(top);
    }

    private AssistantReply nothing(String message) {
        return new AssistantReply(AssistantReply.Kind.UNKNOWN, null, message, false,
                List.of(), null, null, suggest(STARTERS));
    }

    /** The written guide or page is always shown; the model's wording only replaces its one-line summary. */
    private AssistantReply show(CatalogEntry entry, Optional<String> answer, List<String> next) {
        boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
        return new AssistantReply(
                guide ? AssistantReply.Kind.GUIDE : AssistantReply.Kind.PAGE,
                entry.title(), answer.orElse(entry.summary()), answer.isPresent(), entry.steps(), entry.note(),
                new AssistantReply.Link(guide ? "Take me there" : "Open " + entry.title(), entry.route()),
                suggest(next));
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
