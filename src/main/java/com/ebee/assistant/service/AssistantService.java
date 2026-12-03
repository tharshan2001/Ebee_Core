package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantAskRequest;
import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.AssistantSuggestion;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.Identifiers;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Mr. Buzz: finds pages, explains workflows, reads figures and offers forms. Asking never changes anything. */
@Service
public class AssistantService {

    static final List<String> STARTERS = List.of(
            "data-customers-owing", "data-sales", "data-low-stock", "data-active-trips", "action-purchase",
            "guide-place-order", "guide-commissions", "guide-purchase");

    private static final int RETRIEVED = 4;
    /** How far below a page its live figures may score and still be shown instead of it. */
    private static final double NEARLY_AS_GOOD = 0.05;

    private final AssistantCatalog catalog;
    private final KnowledgeIndex index;
    private final AnswerWriter answerWriter;
    private final LiveAnswers liveAnswers;
    private final AssistantProperties properties;
    private final SecurityService securityService;

    public AssistantService(AssistantCatalog catalog, KnowledgeIndex index, AnswerWriter answerWriter,
                            LiveAnswers liveAnswers, AssistantProperties properties, SecurityService securityService) {
        this.catalog = catalog;
        this.index = index;
        this.answerWriter = answerWriter;
        this.liveAnswers = liveAnswers;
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
            return show(entry, "", Optional.empty(), entry.related());
        }
        if (request.text() == null || request.text().isBlank()) {
            throw new IllegalArgumentException("Type a question first.");
        }
        return retrieveAndAnswer(request.text().strip());
    }

    /** RAG: find the closest pages and guides, then have the model answer from the best one. */
    private AssistantReply retrieveAndAnswer(String question) {
        // An order or phone number names exactly what is wanted, so there is nothing to search for.
        Optional<CatalogEntry> lookup = liveAnswers.lookupFor(question).flatMap(catalog::find);
        if (lookup.isPresent()) {
            return show(lookup.get(), question, Optional.empty(), lookup.get().related());
        }
        if (!index.available()) {
            return nothing("Search isn't set up on this server yet. You can still pick a topic:");
        }
        List<KnowledgeIndex.Hit> hits = index.search(question, this::visible, RETRIEVED);
        if (hits.isEmpty()) {
            return nothing("I don't know that one yet. I can find pages and explain how things are done. Try one of these:");
        }
        CatalogEntry best = preferred(hits);
        List<String> others = hits.stream().map(hit -> hit.entry().id()).filter(id -> !id.equals(best.id())).toList();
        // Only written knowledge is put to the model: never live figures, never an action.
        Optional<String> wording = best.type() == CatalogEntry.Type.GUIDE || best.type() == CatalogEntry.Type.PAGE
                ? answerWriter.answer(question, best)
                : Optional.empty();
        return show(best, question, wording, others);
    }

    /** When a page ranks first, its live figures or its guide say more, if either was also retrieved. */
    static CatalogEntry preferred(List<KnowledgeIndex.Hit> hits) {
        CatalogEntry top = hits.get(0).entry();
        // Live figures and guides are already the better answer; only a bare page is ever swapped.
        if (top.type() != CatalogEntry.Type.PAGE) {
            return top;
        }
        Optional<CatalogEntry> figures = hits.stream()
                .filter(hit -> hit.score() >= hits.get(0).score() - NEARLY_AS_GOOD)
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.DATA && entry.related().contains(top.id()))
                .findFirst();
        if (figures.isPresent()) {
            return figures.get();
        }
        return hits.stream()
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.GUIDE && top.related().contains(entry.id()))
                .findFirst()
                .orElse(top);
    }

    private AssistantReply nothing(String message) {
        return new AssistantReply(AssistantReply.Kind.UNKNOWN, null, message, false,
                List.of(), List.of(), null, null, suggest(STARTERS), null);
    }

    /** The written guide or page is always shown; the model's wording only replaces its one-line summary. */
    private AssistantReply show(CatalogEntry entry, String question, Optional<String> wording, List<String> next) {
        if (entry.type() == CatalogEntry.Type.DATA) {
            LiveAnswer.Result result = liveAnswers.answer(entry.id(), question);
            return new AssistantReply(AssistantReply.Kind.DATA, entry.title(), result.summary(), false, List.of(),
                    result.rows(), null, new AssistantReply.Link("See it in Ebee", entry.route()), suggest(next), null);
        }
        if (entry.type() == CatalogEntry.Type.ACTION) {
            return new AssistantReply(AssistantReply.Kind.PURCHASE, entry.title(), entry.summary(), false, List.of(),
                    List.of(), null, null, suggest(next),
                    new AssistantReply.Prefill(Identifiers.quantity(question).orElse(null),
                            Identifiers.unitPrice(question).orElse(null)));
        }
        boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
        return new AssistantReply(
                guide ? AssistantReply.Kind.GUIDE : AssistantReply.Kind.PAGE,
                entry.title(), wording.orElse(entry.summary()), wording.isPresent(), entry.steps(), List.of(),
                entry.note(), new AssistantReply.Link(guide ? "Take me there" : "Open " + entry.title(), entry.route()),
                suggest(next), null);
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
