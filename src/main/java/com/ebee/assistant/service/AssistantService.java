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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** Mr. Buzz's side of the conversation. Talking changes nothing; changes happen only through approval. */
@Service
public class AssistantService {

    private static final int RETRIEVED = 6;
    /** The choice that means none of the offered entries: talk about it instead. */
    static final String JUST_CHAT = "chat";
    private static final Pattern ASKING_HOW =
            Pattern.compile("^\\s*(how|where|what|why|when|who|explain|can you explain|show me how)\\b",
                    Pattern.CASE_INSENSITIVE);

    private static final Pattern ADDING =
            Pattern.compile("\\b(add|create|new|register)\\b", Pattern.CASE_INSENSITIVE);

    private static final Pattern GREETING = Pattern.compile(
            "^\\W*(hi|hello|hey|good (morning|afternoon|evening|night)|thanks|thank you|how are you)"
                    + "( there| buzz| mr\\.? buzz)?\\W*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern ASKING_ABOUT_BUZZ = Pattern.compile(
            "^\\W*(who are you|what are you|what can you do|help)\\W*$", Pattern.CASE_INSENSITIVE);
    /** Asking for words to be written or ideas given, even when they mention something Ebee has a page for. */
    private static final Pattern COMPOSING = Pattern.compile(
            "^\\s*(please |can you |could you )?(help me (write|draft)|write (me )?(a|an)\\b|draft\\b(?! a purchase)|"
                    + "compose\\b|translate\\b|suggest\\b|give me (some |an? )?(tips?|ideas?)|tell me (a |an |some)"
                    + "(joke|story|thing)|explain .*\\b(means?|simply)\\b|what (do you think|does .* mean))",
            Pattern.CASE_INSENSITIVE);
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
        if (request.choice() != null) {
            return chosen(message, request, onText);
        }
        if (task == null) {
            return talk(message, true, request, onText);
        }
        if (task.paused()) {
            return afterCancelling(task, message, request, onText);
        }
        if (TaskConversation.cancels(message)) {
            return tasks.cancel(task);
        }
        // A question in the middle of a task is answered, and the task waits.
        if (ASKING_HOW.matcher(message).find() || message.endsWith("?")) {
            return talk(message, false, request, onText).withTask(task, tasks.reminder(task));
        }
        return tasks.carryOn(task, message);
    }

    /** A cancelled task is out of the way, but stays within reach until another one starts. */
    private AssistantReply afterCancelling(TaskState task, String message, ChatRequest request,
                                           Consumer<String> onText) {
        Optional<String> rest = TaskConversation.resumes(message);
        if (rest.isPresent()) {
            return tasks.resume(task, rest.get());
        }
        if (TaskConversation.cancels(message)) {
            AssistantReply dropped = tasks.cancel(task);
            return AssistantReply.say(dropped.kind(), "Okay. Nothing was changed.", false, null, null);
        }
        AssistantReply reply = talk(message, true, request, onText);
        return reply.task() == null ? reply.withTask(task, null) : reply;
    }

    /**
     * Answers a message that is not part of a task, which may be the start of one. Conversation is the normal
     * case: Ebee's own pages, figures and tasks step in only when the message is clearly about them.
     */
    private AssistantReply talk(String message, boolean mayStartTask, ChatRequest request, Consumer<String> onText) {
        List<ChatTurn> history = request.history();
        if (ASKING_ABOUT_BUZZ.matcher(message).find()) {
            return AssistantReply.say(AssistantReply.Kind.PAGE, ABOUT_BUZZ, false, null, null);
        }
        if (GREETING.matcher(message).find() || COMPOSING.matcher(message).find()) {
            return chatFreely(message, history, onText);
        }
        boolean asking = ASKING_HOW.matcher(message).find();
        if (mayStartTask && request.forms()) {
            Optional<AssistantReply> named = Changes.reply(message).or(() -> NewRecords.reply(message))
                    .or(() -> Lookups.reply(message));
            if (named.isPresent()) {
                return named.get();
            }
        }
        boolean doing = mayStartTask && !asking && Ranking.intent(message) == Ranking.Intent.DOING;
        Optional<CatalogEntry> lookup = liveAnswers.lookupFor(message).flatMap(catalog::find);
        // "Add customer ... 0771234567" is a request to add, not to look that number up.
        if (lookup.isPresent() && !doing) {
            return show(lookup.get(), message);
        }
        List<KnowledgeIndex.Hit> hits = index.search(message, this::visible, RETRIEVED).stream()
                // "How do I add a product?" wants an explanation, not the task.
                .filter(hit -> (mayStartTask && !asking) || !hit.entry().adds())
                .toList();
        Ranking.Decision decision = Ranking.decide(message, hits);
        if (decision.show() != null) {
            return open(decision.show(), message, request.forms());
        }
        return followedUp(message, history).orElseGet(() -> decision.offer().isEmpty()
                ? chatFreely(message, history, onText)
                : ask(decision.offer()));
    }

    /** A form where the app can show one; otherwise the conversation, or just the page. */
    private AssistantReply open(CatalogEntry entry, String message, boolean forms) {
        Optional<String> form = forms ? Forms.of(entry) : Optional.empty();
        if (form.isPresent()) {
            return AssistantReply.form(entry.title(), "Fill this in. You'll see a summary before anything is saved.",
                    form.get());
        }
        return entry.type() == CatalogEntry.Type.ACTION ? tasks.start(entry.id(), message) : show(entry, message);
    }

    /** Not sure enough to pick: the person picks, or says it was only talk. */
    private static AssistantReply ask(List<CatalogEntry> entries) {
        List<AssistantReply.Choice> choices = new ArrayList<>(entries.stream()
                .map(entry -> new AssistantReply.Choice(entry.id(), label(entry))).toList());
        choices.add(new AssistantReply.Choice(JUST_CHAT, "None of these, just chat"));
        return AssistantReply.ask("I'm not sure what you mean. Is it one of these?", choices);
    }

    private static String label(CatalogEntry entry) {
        return switch (entry.type()) {
            case PAGE -> "Open " + entry.title();
            case GUIDE -> "How to: " + entry.title();
            case DATA -> "Show: " + entry.title();
            case ACTION, FORM -> entry.title() + " now";
        };
    }

    /** What the person picked from the choices offered for {@code message}. */
    private AssistantReply chosen(String message, ChatRequest request, Consumer<String> onText) {
        TaskState task = request.task();
        AssistantReply reply = JUST_CHAT.equals(request.choice())
                ? chatFreely(message, request.history(), onText)
                : open(catalog.find(request.choice()).filter(this::visible)
                        .orElseThrow(() -> new IllegalArgumentException("I can't open that.")), message,
                        request.forms());
        if (task == null || reply.task() != null) {
            return reply;
        }
        return reply.withTask(task, task.paused() ? null : tasks.reminder(task));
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
            CatalogEntry before = Ranking.decide(turn.text(), index.search(turn.text(), this::visible, RETRIEVED)).show();
            return before != null && before.type() == CatalogEntry.Type.DATA
                    ? Optional.of(show(before, message))
                    : Optional.empty();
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
                    result.rows(), null, new AssistantReply.Link("See it in Ebee", entry.route()), null, null, List.of(), null, null);
        }
        boolean guide = entry.type() == CatalogEntry.Type.GUIDE;
        return new AssistantReply(
                guide ? AssistantReply.Kind.GUIDE : AssistantReply.Kind.PAGE,
                entry.title(), entry.summary(), false, entry.steps(), List.of(),
                entry.note(), new AssistantReply.Link(guide ? "Take me there" : "Open " + entry.title(), entry.route()),
                null, null, List.of(), null, null);
    }

    private boolean visible(CatalogEntry entry) {
        return entry.audience().allows(securityService.isSuperAdmin());
    }
}
