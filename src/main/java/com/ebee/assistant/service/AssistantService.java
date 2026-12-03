package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantHomeResponse;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.ChatTurn;
import com.ebee.assistant.dto.TaskState;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.common.security.SecurityService;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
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

    /** Below this, a match is too loose to interrupt a conversation with a page or a guide. */
    static final double SHOW_FROM = 0.5;
    private static final Pattern GREETING = Pattern.compile(
            "^\\W*(hi|hello|hey|good (morning|afternoon|evening|night)|thanks|thank you|how are you)"
                    + "( there| buzz| mr\\.? buzz)?\\W*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASKING_ABOUT_BUZZ = Pattern.compile(
            "^\\W*(who are you|what are you|what can you do|help)\\W*$", Pattern.CASE_INSENSITIVE);
    /** Asking for words to be written or ideas given, even when they mention something Ebee has a page for. */
    private static final Pattern COMPOSING = Pattern.compile(
            "^\\s*(please |can you |could you )?(help me (write|draft)|write (me )?(a|an)\\b|draft\\b|compose\\b|"
                    + "translate\\b|give me (some )?(tips|ideas)|tell me a (joke|story))", Pattern.CASE_INSENSITIVE);
    private static final Pattern FOLLOWING_UP =
            Pattern.compile("^\\s*(and|what about|how about|same for)\\b", Pattern.CASE_INSENSITIVE);
    private static final String ABOUT_BUZZ = "I'm Mr. Buzz. You can chat with me about anything, ask where things "
            + "are in Ebee or how they're done, ask about sales, stock and money, or tell me to add a product, "
            + "customer, supplier or expense, or to prepare a purchase.";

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
        return chat(request, null);
    }

    /** @param onText hears a free-talk reply as it is written; every other reply arrives whole */
    public AssistantReply chat(ChatRequest request, Consumer<String> onText) {
        if (!properties.enabled()) {
            throw new IllegalStateException("Mr. Buzz is switched off.");
        }
        String message = request.message().strip();
        TaskState task = request.task();
        if (task == null) {
            return talk(message, true, request.history(), onText);
        }
        if (task.paused()) {
            return afterCancelling(task, message, request.history(), onText);
        }
        if (TaskConversation.cancels(message)) {
            return tasks.cancel(task);
        }
        // A question in the middle of a task is answered, and the task waits.
        if (ASKING_HOW.matcher(message).find() || message.endsWith("?")) {
            return talk(message, false, request.history(), onText).withTask(task, tasks.reminder(task));
        }
        return tasks.carryOn(task, message);
    }

    /** A cancelled task is out of the way, but stays within reach until another one starts. */
    private AssistantReply afterCancelling(TaskState task, String message, List<ChatTurn> history,
                                           Consumer<String> onText) {
        Optional<String> rest = TaskConversation.resumes(message);
        if (rest.isPresent()) {
            return tasks.resume(task, rest.get());
        }
        if (TaskConversation.cancels(message)) {
            AssistantReply dropped = tasks.cancel(task);
            return AssistantReply.say(dropped.kind(), "Okay. Nothing was changed.", false, null, null);
        }
        AssistantReply reply = talk(message, true, history, onText);
        return reply.task() == null ? reply.withTask(task, null) : reply;
    }

    /**
     * Answers a message that is not part of a task, which may be the start of one. Conversation is the normal
     * case: Ebee's own pages, figures and tasks step in only when the message is clearly about them.
     */
    private AssistantReply talk(String message, boolean mayStartTask, List<ChatTurn> history,
                                Consumer<String> onText) {
        if (ASKING_ABOUT_BUZZ.matcher(message).find()) {
            return AssistantReply.say(AssistantReply.Kind.PAGE, ABOUT_BUZZ, false, null, null);
        }
        if (GREETING.matcher(message).find() || COMPOSING.matcher(message).find()) {
            return chatFreely(message, history, onText);
        }
        boolean asking = ASKING_HOW.matcher(message).find();
        boolean adding = mayStartTask && !asking && ADDING.matcher(message).find();
        Optional<CatalogEntry> lookup = liveAnswers.lookupFor(message).flatMap(catalog::find);
        // "Add customer ... 0771234567" is a request to add, not to look that number up.
        if (lookup.isPresent() && !adding) {
            return show(lookup.get(), message);
        }
        List<KnowledgeIndex.Hit> hits = index.search(message, this::visible, RETRIEVED).stream()
                // "How do I add a product?" wants an explanation, not the task.
                .filter(hit -> (mayStartTask && !asking) || hit.entry().type() != CatalogEntry.Type.ACTION)
                .toList();
        boolean clear = !hits.isEmpty() && (hits.get(0).score() >= SHOW_FROM
                || (adding && hits.get(0).entry().type() == CatalogEntry.Type.ACTION));
        if (!clear) {
            return followedUp(message, history).orElseGet(() -> chatFreely(message, history, onText));
        }
        CatalogEntry best = preferred(hits);
        return best.type() == CatalogEntry.Type.ACTION ? tasks.start(best.id(), message) : show(best, message);
    }

    /** "And last month?" after a question about figures asks for the same figures again, read afresh. */
    private Optional<AssistantReply> followedUp(String message, List<ChatTurn> history) {
        if (!FOLLOWING_UP.matcher(message).find()) {
            return Optional.empty();
        }
        for (int i = history.size() - 1; i >= 0; i--) {
            ChatTurn turn = history.get(i);
            if (turn.speaker() != ChatTurn.Speaker.USER || FOLLOWING_UP.matcher(turn.text()).find()) {
                continue;
            }
            List<KnowledgeIndex.Hit> hits = index.search(turn.text(), this::visible, RETRIEVED);
            if (hits.isEmpty() || hits.get(0).score() < SHOW_FROM) {
                return Optional.empty();
            }
            CatalogEntry before = preferred(hits);
            return before.type() == CatalogEntry.Type.DATA ? Optional.of(show(before, message)) : Optional.empty();
        }
        return Optional.empty();
    }

    /** The model simply talks, and is labelled as doing so. */
    private AssistantReply chatFreely(String message, List<ChatTurn> history, Consumer<String> onText) {
        return answerWriter.chat(message, history, onText)
                .map(text -> AssistantReply.say(AssistantReply.Kind.CHAT, text, true,
                        "General AI answer, not from Ebee. It can be wrong.", null))
                .orElseGet(() -> AssistantReply.say(AssistantReply.Kind.UNKNOWN,
                        "I couldn't answer that just now. Try again in a moment, or ask me about orders, stock, "
                                + "money or how something is done.", false, null, null));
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
