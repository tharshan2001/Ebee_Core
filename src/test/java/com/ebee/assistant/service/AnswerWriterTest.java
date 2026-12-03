package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.model.CatalogEntry;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AnswerWriterTest {

    private final CatalogEntry transfer =
            new AssistantCatalog(new ObjectMapper()).find("guide-stock-transfer").orElseThrow();
    private final ChatModel model = mock(ChatModel.class);

    @SuppressWarnings("unchecked")
    private AnswerWriter writer(ChatModel available, int perMinute) {
        ObjectProvider<ChatModel> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(available);
        return new AnswerWriter(provider, new AssistantProperties(true,
                new AssistantProperties.Retrieval("", 0.35),
                new AssistantProperties.Answer(Duration.ofSeconds(2), perMinute)));
    }

    private void modelSays(String text) {
        when(model.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
    }

    @Test
    void sendsTheGuidelinesAndTheRetrievedPassage() {
        modelSays("<think></think>The stock leaves when you press Dispatch.");

        Optional<String> answer = writer(model, 8).answer("when does stock leave? {x}", transfer);

        assertThat(answer).contains("The stock leaves when you press Dispatch.");
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(model).call(prompt.capture());
        assertThat(prompt.getValue().getContents())
                .contains("Answer only from CONTEXT")
                .contains("Press Dispatch when the stock leaves.")
                .contains("when does stock leave? {x}");
    }

    @Test
    void dropsAnswersThePassageDoesNotSupport() {
        String passage = AnswerWriter.passage(transfer);

        assertThat(AnswerWriter.check("NOT_FOUND", passage, "q")).isEmpty();
        assertThat(AnswerWriter.check("Where do I move stock?", passage, "where do I move stock?")).isEmpty();
        assertThat(AnswerWriter.check("The stock leaves after 14 days.", passage, "q")).isEmpty();
        assertThat(AnswerWriter.check("See http://example.com", passage, "q")).isEmpty();
        assertThat(AnswerWriter.check("Drivers receive monthly salary bonuses.", passage, "q")).isEmpty();
        assertThat(AnswerWriter.check("x".repeat(700), passage, "q")).isEmpty();
    }

    @Test
    void doesNotAskTheModelAboutABarePage() {
        CatalogEntry page = new AssistantCatalog(new ObjectMapper()).find("page-expenses").orElseThrow();

        assertThat(writer(model, 8).answer("q", page)).isEmpty();
        org.mockito.Mockito.verifyNoInteractions(model);
    }

    @Test
    void worksWithoutAModel() {
        assertThat(writer(null, 8).answer("q", transfer)).isEmpty();
    }

    @Test
    void aFailingModelIsNotAnError() {
        when(model.call(any(Prompt.class))).thenThrow(new IllegalStateException("down"));

        assertThat(writer(model, 8).answer("q", transfer)).isEmpty();
    }

    @Test
    void staysUnderTheModelServersRateLimit() {
        modelSays("Press Dispatch when the stock leaves.");
        AnswerWriter writer = writer(model, 2);

        for (int i = 0; i < 5; i++) {
            writer.answer("q", transfer);
        }

        verify(model, times(2)).call(any(Prompt.class));
    }

    @Test
    void onlyWholeEarlierExchangesAreRemembered() {
        var user = com.ebee.assistant.dto.ChatTurn.Speaker.USER;
        var model = com.ebee.assistant.dto.ChatTurn.Speaker.ASSISTANT;
        var history = java.util.List.of(
                new com.ebee.assistant.dto.ChatTurn(user, "sales today"),
                new com.ebee.assistant.dto.ChatTurn(user, "hi"),
                new com.ebee.assistant.dto.ChatTurn(model, "Hello!"));

        assertThat(AnswerWriter.remembered(history)).extracting(m -> m.getText()).containsExactly("hi", "Hello!");
    }

    @Test
    void aReplyStillBeingWrittenHidesReasoningTagsAndLinks() {
        assertThat(AnswerWriter.visible("<thi")).isEmpty();
        assertThat(AnswerWriter.visible("<think>hmm")).isEmpty();
        assertThat(AnswerWriter.visible("<think>\n\n</think>\n\nHello **there**")).isEqualTo("Hello there");
        assertThat(AnswerWriter.visible("See http://exa")).isEqualTo("See");
        assertThat(AnswerWriter.finished("See http://example.com")).isEmpty();
    }
}
