package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.TaskState;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.common.security.SecurityService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/** Mr. Buzz's side of the conversation. Talking changes nothing; changes happen only through approval. */
@Service
public class AssistantService {

    private static final int RETRIEVED = 4;
    /** How far below a page its live figures may score and still be shown instead of it. */
    private static final double NEARLY_AS_GOOD = 0.05;
    private static final Pattern ASKING_HOW =
            Pattern.compile("^\\s*(how|where|what|why|when|who|explain|can you explain|show me how)\\b",
                    Pattern.CASE_INSENSITIVE);

    private static final Pattern ADDING =
            Pattern.compile("\\b(add|create|new|register)\\b", Pattern.CASE_INSENSITIVE);

    private final AssistantCatalog catalog;
    private final KnowledgeIndex index;
    private final AnswerWriter answerWriter;
    private final LiveAnswers liveAnswers;
    private final TaskConversation tasks;
    private final AssistantProperties properties;
    private final SecurityService securityService;

    public AssistantService(AssistantCatalog catalog, KnowledgeIndex index, AnswerWriter answerWriter,
                            LiveAnswers liveAnswers, TaskConversation tasks, AssistantProperties properties,
                            SecurityService securityService) {
        this.catalog = catalog;
        this.index = index;
        this.answerWriter = answerWriter;
        this.liveAnswers = liveAnswers;
        this.tasks = tasks;
        this.properties = properties;
        this.securityService = securityService;
    }

    public AssistantHomeResponse home() {
        return new AssistantHomeResponse(properties.enabled());
    }

    public AssistantReply chat(ChatRequest request) {
        if (!properties.enabled()) {
            throw new IllegalStateException("Mr. Buzz is switched off.");
        }
        String message = request.message().strip();
        TaskState task = request.task();
        if (task == null) {
            return talk(message, true);
        }
        if (TaskConversation.cancels(message)) {
            return tasks.cancel(task);
        }
        // A question in the middle of a task is answered, and the task waits.
        if (ASKING_HOW.matcher(message).find() || message.endsWith("?")) {
            return talk(message, false).withTask(task, tasks.reminder(task));
        }
        return tasks.carryOn(task, message);
    }

    /** Answers a message that is not part of a task, which may be the start of one. */
    private AssistantReply talk(String message, boolean mayStartTask) {
        boolean asking = ASKING_HOW.matcher(message).find();
        Optional<CatalogEntry> lookup = liveAnswers.lookupFor(message).flatMap(catalog::find);
        // "Add customer ... 0771234567" is a request to add, not to look that number up.
        if (lookup.isPresent() && !(mayStartTask && !asking && ADDING.matcher(message).find())) {
            return show(lookup.get(), message);
        }
        List<KnowledgeIndex.Hit> hits = index.search(message, this::visible, RETRIEVED).stream()
                // "How do I add a product?" wants an explanation, not the task.
                .filter(hit -> (mayStartTask && !asking) || hit.entry().type() != CatalogEntry.Type.ACTION)
                .toList();
        if (hits.isEmpty()) {
            return chatFreely(message);
        }
        CatalogEntry best = preferred(hits);
        return best.type() == CatalogEntry.Type.ACTION ? tasks.start(best.id(), message) : show(best, message);
    }

    /** Nothing in Ebee's knowledge matched, so the model simply talks, and is labelled as doing so. */
    private AssistantReply chatFreely(String message) {
        return answerWriter.chat(message)
                .map(text -> AssistantReply.say(AssistantReply.Kind.CHAT, text, true,
                        "General AI answer, not from Ebee. It can be wrong.", null))
                .orElseGet(() -> AssistantReply.say(AssistantReply.Kind.UNKNOWN,
                        "I can't answer that one. Ask me about orders, stock, money or how something is done, "
                                + "or tell me to add a product or prepare a purchase.", false, null, null));
    }

    private AssistantReply show(CatalogEntry entry, String message) {
        if (entry.type() == CatalogEntry.Type.DATA) {
            LiveAnswer.Result result = liveAnswers.answer(entry.id(), message);
            return new AssistantReply(AssistantReply.Kind.DATA, entry.title(), result.summary(), false, List.of(),
                    result.rows(), null, new AssistantReply.Link("See it in Ebee", entry.route()), null, null);
        }
        // Only written knowledge is put to the model: never live figures.
        Optional<String> wording = answerWriter.answer(message, entry);
        boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
        return new AssistantReply(
                guide ? AssistantReply.Kind.GUIDE : AssistantReply.Kind.PAGE,
                entry.title(), wording.orElse(entry.summary()), wording.isPresent(), entry.steps(), List.of(),
                entry.note(), new AssistantReply.Link(guide ? "Take me there" : "Open " + entry.title(), entry.route()),
                null, null);
    }

    /** When a page ranks first, its live figures or its guide say more, if either was also retrieved. */
    static CatalogEntry preferred(List<KnowledgeIndex.Hit> hits) {
        CatalogEntry top = hits.get(0).entry();
        if (top.type() != CatalogEntry.Type.PAGE) {
            return top;
        }
        Optional<CatalogEntry> figures = hits.stream()
                .filter(hit -> hit.score() >= hits.get(0).score() - NEARLY_AS_GOOD)
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.DATA && entry.related().contains(top.id()))
                .findFirst();
        return figures.orElseGet(() -> hits.stream()
                .map(KnowledgeIndex.Hit::entry)
                .filter(entry -> entry.type() == CatalogEntry.Type.GUIDE && top.related().contains(entry.id()))
                .findFirst()
                .orElse(top));
    }

    private boolean visible(CatalogEntry entry) {
        return entry.audience().allows(securityService.isSuperAdmin());
    }
}
