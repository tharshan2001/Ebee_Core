package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.ChatTurn;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Mr. Buzz's calls to the model: free talk, and picking details out of a message. Written guides are shown as
 * written and never reworded: a small model can turn an instruction into its opposite.
 */
@Component
public class AnswerWriter {

    private static final Logger log = LoggerFactory.getLogger(AnswerWriter.class);
    private static final int MAX_CHAT_CHARS = 1500;
    private static final int MAX_CHAT_TOKENS = 400;
    private static final double CHAT_TEMPERATURE = 0.5;
    /** Free talk is longer than a worded guide, and the user watches it arrive. */
    private static final Duration CHAT_TIMEOUT = Duration.ofSeconds(60);
    /** Earlier exchanges put to the model; its context is small. */
    private static final int REMEMBERED_EXCHANGES = 3;
    private static final int REMEMBERED_CHARS = 500;
    private static final String THINK_OPEN = "<think>";
    private static final Pattern THINKING = Pattern.compile("(?s)<think>.*?</think>");

    private final ObjectProvider<ChatModel> chatModel;
    private final AssistantProperties properties;
    private final Clock clock;
    private final String chatGuidelines;
    private final Deque<Long> recentCalls = new ArrayDeque<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @org.springframework.beans.factory.annotation.Autowired
    public AnswerWriter(ObjectProvider<ChatModel> chatModel, AssistantProperties properties) {
        this(chatModel, properties, Clock.systemUTC());
    }

    AnswerWriter(ObjectProvider<ChatModel> chatModel, AssistantProperties properties, Clock clock) {
        this.chatModel = chatModel;
        this.properties = properties;
        this.clock = clock;
        this.chatGuidelines = prompt("assistant/prompts/chat.md");
    }

    private static String prompt(String path) {
        try {
            return new ClassPathResource(path).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read " + path, e);
        }
    }

    /**
     * Free talk. Shown labelled, as it cannot be checked.
     *
     * @param onText given the reply so far each time it grows; null to wait for the whole reply
     */
    public Optional<String> chat(String message, List<ChatTurn> history, Consumer<String> onText) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null || !takeSlot()) {
            return Optional.empty();
        }
        List<Message> messages = new ArrayList<>(remembered(history));
        messages.add(new UserMessage(message));
        ChatClient.ChatClientRequestSpec request = ChatClient.create(model).prompt()
                .system(chatGuidelines)
                .options(ChatOptions.builder().maxTokens(MAX_CHAT_TOKENS).temperature(CHAT_TEMPERATURE).build())
                .messages(messages);
        if (onText == null) {
            return await(CompletableFuture.supplyAsync(() -> request.call().content(), executor), CHAT_TIMEOUT)
                    .flatMap(AnswerWriter::finished);
        }
        return streamed(request, onText).flatMap(AnswerWriter::finished);
    }

    /** Reads the reply piece by piece on the calling thread, keeping what arrived if time runs out. */
    private Optional<String> streamed(ChatClient.ChatClientRequestSpec request, Consumer<String> onText) {
        StringBuilder raw = new StringBuilder();
        long deadline = clock.millis() + CHAT_TIMEOUT.toMillis();
        String shown = "";
        try (Stream<String> pieces = request.stream().content().timeout(properties.answer().timeout()).toStream()) {
            Iterator<String> next = pieces.iterator();
            while (clock.millis() < deadline && next.hasNext()) {
                raw.append(next.next());
                String visible = visible(raw.toString());
                if (!visible.equals(shown)) {
                    shown = visible;
                    onText.accept(visible);
                }
            }
        } catch (UncheckedIOException e) {
            // The reader has gone; there is nobody left to answer.
            return Optional.empty();
        } catch (RuntimeException e) {
            log.warn("Mr. Buzz model stream failed: {}", e.getClass().getSimpleName());
        }
        return Optional.of(raw.toString());
    }

    /** Whole earlier exchanges only, newest last: a question without the model's reply teaches it nothing. */
    static List<Message> remembered(List<ChatTurn> history) {
        List<Message> messages = new ArrayList<>();
        for (int i = 1; i < history.size(); i++) {
            ChatTurn asked = history.get(i - 1);
            ChatTurn replied = history.get(i);
            if (asked.speaker() == ChatTurn.Speaker.USER && replied.speaker() == ChatTurn.Speaker.ASSISTANT) {
                messages.add(new UserMessage(clip(asked.text(), REMEMBERED_CHARS)));
                messages.add(new AssistantMessage(clip(replied.text(), REMEMBERED_CHARS)));
            }
        }
        return messages.subList(Math.max(0, messages.size() - 2 * REMEMBERED_EXCHANGES), messages.size());
    }

    /** What may be shown of a reply still being written: no reasoning, half a tag or link. */
    static String visible(String raw) {
        String text = THINKING.matcher(raw).replaceAll("");
        int open = text.indexOf(THINK_OPEN);
        if (open >= 0) {
            text = text.substring(0, open);
        }
        int tag = text.lastIndexOf('<');
        if (tag >= 0 && THINK_OPEN.startsWith(text.substring(tag))) {
            text = text.substring(0, tag);
        }
        int link = text.indexOf("http");
        if (link >= 0) {
            text = text.substring(0, link);
        }
        return clip(KnowledgeIndex.plain(text).strip(), MAX_CHAT_CHARS);
    }

    /** The reply to keep, or empty when there is nothing fit to show. Links are dropped: they may be invented. */
    static Optional<String> finished(String raw) {
        String text = KnowledgeIndex.plain(THINKING.matcher(raw).replaceAll("")).strip();
        if (text.isEmpty() || text.contains(THINK_OPEN) || text.contains("http")) {
            return Optional.empty();
        }
        return Optional.of(clip(text, MAX_CHAT_CHARS));
    }

    private static String clip(String text, int limit) {
        return text.length() > limit ? text.substring(0, limit) + "..." : text;
    }

    /** One model call, or empty if there is no model, no free slot, no answer in time or an error. */
    Optional<String> complete(String system, String user) {
        ChatModel model = chatModel.getIfAvailable();
        if (model == null || !takeSlot()) {
            return Optional.empty();
        }
        CompletableFuture<String> call = CompletableFuture.supplyAsync(() -> ChatClient.create(model).prompt()
                .system(system)
                // Plain concatenation: what the user typed must not be read as a prompt template.
                .messages(new UserMessage(user))
                .call()
                .content(), executor);
        return await(call, properties.answer().timeout());
    }

    private static Optional<String> await(CompletableFuture<String> call, Duration limit) {
        try {
            return Optional.ofNullable(call.get(limit.toMillis(), TimeUnit.MILLISECONDS));
        } catch (TimeoutException e) {
            call.cancel(true);
            log.warn("Mr. Buzz model did not answer in time");
        } catch (ExecutionException e) {
            // The message is deliberately left out of the log: it may name a customer.
            log.warn("Mr. Buzz model call failed: {}", e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return Optional.empty();
    }

    private synchronized boolean takeSlot() {
        long now = clock.millis();
        while (!recentCalls.isEmpty() && now - recentCalls.peekFirst() >= 60_000) {
            recentCalls.pollFirst();
        }
        if (recentCalls.size() >= properties.answer().perMinute()) {
            return false;
        }
        recentCalls.addLast(now);
        return true;
    }
}
