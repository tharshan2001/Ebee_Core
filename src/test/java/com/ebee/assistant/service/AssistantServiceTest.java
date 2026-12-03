package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.TaskState;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.assistant.service.live.LiveAnswer;
import com.ebee.common.security.SecurityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantServiceTest {

    private final AssistantCatalog catalog = new AssistantCatalog(new ObjectMapper());
    private final SecurityService securityService = mock(SecurityService.class);
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);
    private final AnswerWriter writer = mock(AnswerWriter.class);
    private final LiveAnswers liveAnswers = mock(LiveAnswers.class);
    private final TaskConversation tasks = mock(TaskConversation.class);
    private final AssistantService service = service(true);

    private AssistantService service(boolean enabled) {
        AssistantProperties properties = new AssistantProperties(enabled,
                new AssistantProperties.Retrieval("", 0.35), new AssistantProperties.Answer(Duration.ofSeconds(1), 8));
        return new AssistantService(catalog, index, writer, liveAnswers, tasks, properties, securityService);
    }

    private AssistantReply say(String text, TaskState task) {
        return service.chat(new ChatRequest(text, task));
    }

    private void retrieves(String... ids) {
        when(index.search(anyString(), any(), anyInt())).thenAnswer(call -> {
            Predicate<CatalogEntry> visible = call.getArgument(1);
            return List.of(ids).stream().map(id -> catalog.find(id).orElseThrow()).filter(visible)
                    .map(entry -> new KnowledgeIndex.Hit(entry, 0.8)).toList();
        });
    }

    private static AssistantReply asked(String text) {
        return AssistantReply.say(AssistantReply.Kind.TASK, text, false, null, null);
    }

    @Test
    void wantingToDoSomethingStartsTheTask() {
        retrieves("action-add-product", "page-products");
        when(tasks.start("action-add-product", "i wanna add product")).thenReturn(asked("What is it called?"));

        assertThat(say("i wanna add product", null).text()).isEqualTo("What is it called?");
    }

    @Test
    void askingHowDoesNotStartTheTask() {
        retrieves("action-add-product", "page-products");
        when(writer.answer(anyString(), any())).thenReturn(Optional.empty());

        assertThat(say("how do I add a product?", null).kind()).isEqualTo(AssistantReply.Kind.PAGE);
        verify(tasks, never()).start(anyString(), anyString());
    }

    @Test
    void anAnswerDuringATaskGoesToTheTask() {
        TaskState state = new TaskState("action-add-product", Map.of(), "name", null);
        when(tasks.carryOn(state, "Chilli powder")).thenReturn(asked("Which category?"));

        assertThat(say("Chilli powder", state).text()).isEqualTo("Which category?");
        verifyNoInteractions(index);
    }

    @Test
    void aQuestionDuringATaskIsAnsweredAndTheTaskWaits() {
        TaskState state = new TaskState("action-add-product", Map.of(), "name", null);
        retrieves("data-low-stock");
        when(liveAnswers.answer(anyString(), anyString())).thenReturn(new LiveAnswer.Result("Nothing is low.", List.of()));
        when(tasks.reminder(state)).thenReturn("Back to your task: What is it called?");

        AssistantReply reply = say("what is running low?", state);

        assertThat(reply.text()).isEqualTo("Nothing is low.");
        assertThat(reply.task()).isEqualTo(state);
        assertThat(reply.note()).contains("Back to your task");
        verifyNoInteractions(writer);
    }

    @Test
    void anythingElseIsTalkedAboutAndLabelled() {
        retrieves();
        when(writer.chat("tell me a joke")).thenReturn(Optional.of("Why did the bee..."));

        AssistantReply reply = say("tell me a joke", null);

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.CHAT);
        assertThat(reply.note()).contains("not from Ebee");
    }

    @Test
    void superAdminPagesAreHiddenFromAdmins() {
        retrieves("page-ip-whitelist");
        when(writer.chat(anyString())).thenReturn(Optional.empty());
        when(writer.answer(anyString(), any())).thenReturn(Optional.empty());

        assertThat(say("ip whitelist", null).kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        when(securityService.isSuperAdmin()).thenReturn(true);
        assertThat(say("ip whitelist", null).link().route()).isEqualTo("/admin/ip-whitelist");
    }

    @Test
    void switchedOffByDefault() {
        assertThat(service(false).home().enabled()).isFalse();
        assertThatThrownBy(() -> service(false).chat(new ChatRequest("hi", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void guideWithoutStepsFailsToLoad() {
        assertThatThrownBy(() -> AssistantCatalog.parseGuide("x.md", "---\nid: x\n---\nno steps"))
                .isInstanceOf(IllegalStateException.class);
    }
}
