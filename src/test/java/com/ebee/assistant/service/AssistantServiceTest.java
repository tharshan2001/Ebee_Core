package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.ChatTurn;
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
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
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

    private static TaskState cancelledSupplier() {
        return new TaskState("action-add-supplier", Map.of("name", "Anton"), "city", null, true);
    }

    @Test
    void continuingPicksUpACancelledTaskWithoutSearching() {
        TaskState state = cancelledSupplier();
        when(tasks.resume(state, "city is Mannar")).thenReturn(asked("Which district?"));

        assertThat(say("continue from there city is Mannar", state).text()).isEqualTo("Which district?");
        verifyNoInteractions(index);
    }

    @Test
    void aCancelledTaskStaysWithinReachWhileTalking() {
        TaskState state = cancelledSupplier();
        retrieves();
        when(writer.chat(anyString(), anyList(), isNull())).thenReturn(Optional.of("Sure."));

        AssistantReply reply = say("tell me about bees", state);

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.CHAT);
        assertThat(reply.task()).isEqualTo(state);
        assertThat(reply.note()).doesNotContain("null");
        verify(tasks, never()).carryOn(any(), anyString());
    }

    @Test
    void onlyAskingToContinueResumes() {
        assertThat(TaskConversation.resumes("continue")).contains("");
        assertThat(TaskConversation.resumes("ok let's carry on with it")).contains("");
        assertThat(TaskConversation.resumes("Continue from where we left off, and city is Jaffna"))
                .contains("city is Jaffna");
        assertThat(TaskConversation.resumes("how do I continue a trip?")).isEmpty();
        assertThat(TaskConversation.resumes("continued sales this month")).isEmpty();
    }

    @Test
    void anythingElseIsTalkedAboutAndLabelled() {
        retrieves();
        when(writer.chat(eq("tell me a joke"), anyList(), isNull())).thenReturn(Optional.of("Why did the bee..."));

        AssistantReply reply = say("tell me a joke", null);

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.CHAT);
        assertThat(reply.note()).contains("not from Ebee");
    }

    @Test
    void superAdminPagesAreHiddenFromAdmins() {
        retrieves("page-ip-whitelist");
        when(writer.chat(anyString(), anyList(), any())).thenReturn(Optional.empty());

        assertThat(say("ip whitelist", null).kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        when(securityService.isSuperAdmin()).thenReturn(true);
        assertThat(say("ip whitelist", null).link().route()).isEqualTo("/admin/ip-whitelist");
    }

    private void retrievesAt(double score, String id) {
        when(index.search(anyString(), any(), anyInt()))
                .thenReturn(List.of(new KnowledgeIndex.Hit(catalog.find(id).orElseThrow(), score)));
    }

    private void scores(Map<String, Double> found) {
        when(index.search(anyString(), any(), anyInt())).thenReturn(found.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .map(hit -> new KnowledgeIndex.Hit(catalog.find(hit.getKey()).orElseThrow(), hit.getValue()))
                .toList());
    }

    @Test
    void anUnsureMatchIsAskedAboutInsteadOfGuessed() {
        scores(Map.of("page-accounts", 0.49, "guide-finance-overview", 0.47));

        AssistantReply reply = say("bank balnce", null);

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.CHOICES);
        assertThat(reply.choices()).extracting(AssistantReply.Choice::id)
                .containsExactly("page-accounts", "guide-finance-overview", "chat");
        verifyNoInteractions(writer);
    }

    @Test
    void theKindOfQuestionDecidesBetweenCloseMatches() {
        scores(Map.of("guide-dashboard", 0.55, "data-sales", 0.52));
        when(liveAnswers.answer(anyString(), anyString())).thenReturn(new LiveAnswer.Result("Rs 10.", List.of()));

        assertThat(say("how much did we take", null).kind()).isEqualTo(AssistantReply.Kind.DATA);
    }

    @Test
    void aTaskStartsOnlyWhenDoingSomethingWasAskedFor() {
        scores(Map.of("action-add-product", 0.8));

        assertThat(say("a new name would be nice for our product", null).kind())
                .isEqualTo(AssistantReply.Kind.CHOICES);
        verify(tasks, never()).start(anyString(), anyString());
    }

    @Test
    void theChosenEntryIsOpenedWithoutSearchingAgain() {
        AssistantReply reply = service.chat(new ChatRequest("bank balnce", null, List.of(), "guide-bank-accounts"));

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.GUIDE);
        assertThat(reply.generated()).isFalse();
        verifyNoInteractions(index, writer);
    }

    @Test
    void choosingToChatTalksAndKeepsAWaitingTask() {
        TaskState state = new TaskState("action-add-product", Map.of(), "name", null);
        when(writer.chat(eq("bees?"), anyList(), isNull())).thenReturn(Optional.of("Buzz."));
        when(tasks.reminder(state)).thenReturn("Back to your task.");

        AssistantReply reply = service.chat(new ChatRequest("bees?", state, List.of(), "chat"));

        assertThat(reply.text()).isEqualTo("Buzz.");
        assertThat(reply.task()).isEqualTo(state);
    }

    @Test
    void aChoiceThePersonMayNotSeeIsRefused() {
        assertThatThrownBy(() -> service.chat(new ChatRequest("ip", null, List.of(), "page-ip-whitelist")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void anAppThatShowsFormsGetsOneAndNothingIsStarted() {
        retrieves("action-add-product", "page-products");

        AssistantReply reply = service.chat(new ChatRequest("add a product", null, List.of(), null, true));

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.FORM);
        assertThat(reply.form()).isEqualTo("product");
        verifyNoInteractions(tasks, writer);
    }

    @Test
    void aRequestToChangeARecordGetsItsFormWithoutSearching() {
        AssistantReply reply = service.chat(new ChatRequest("delete a product", null, List.of(), null, true));

        assertThat(reply.form()).isEqualTo("product-delete");
        verifyNoInteractions(tasks, writer, index);
    }

    @Test
    void aRequestToPlaceAnOrderGetsItsFormWithoutSearching() {
        AssistantReply reply = service.chat(new ChatRequest("place an order", null, List.of(), null, true));

        assertThat(reply.form()).isEqualTo("order");
        verifyNoInteractions(tasks, writer, index);
    }

    @Test
    void aRequestForSomebodysDetailsNeverReachesTheModel() {
        AssistantReply reply = service.chat(new ChatRequest("get the sutharshan complete details", null, List.of(), null, true));

        assertThat(reply.form()).isEqualTo("find-view");
        assertThat(reply.query()).isEqualTo("sutharshan");
        verifyNoInteractions(tasks, writer, index);
    }

    @Test
    void anOlderAppIsNotOfferedAChangeForm() {
        retrieves("page-products");
        assertThat(say("delete a product", null).form()).isNull();
    }

    @Test
    void anOlderAppStillAddsByConversation() {
        retrieves("action-add-product");
        when(tasks.start("action-add-product", "add a product")).thenReturn(asked("What is it called?"));
        assertThat(say("add a product", null).text()).isEqualTo("What is it called?");
    }

    @Test
    void anOlderAppIsSentToThePageWhereThereIsOnlyAForm() {
        retrieves("form-add-unit");

        assertThat(say("add a unit", null).link().route()).isEqualTo("/units");
    }

    @Test
    void everyFormEntryNamesAFormAndPurchaseOrdersHaveNone() {
        assertThat(catalog.all()).filteredOn(entry -> entry.type() == CatalogEntry.Type.FORM)
                .allMatch(entry -> Forms.of(entry).isPresent());
        assertThat(Forms.of(catalog.find("action-purchase").orElseThrow())).isEmpty();
        assertThat(Forms.of(catalog.find("guide-units").orElseThrow())).isEmpty();
    }

    @Test
    void aLooseMatchIsTalkedAboutInstead() {
        retrievesAt(0.4, "page-products");
        when(writer.chat(anyString(), anyList(), any())).thenReturn(Optional.of("Sure."));

        assertThat(say("I'm feeling tired today", null).kind()).isEqualTo(AssistantReply.Kind.CHAT);
    }

    @Test
    void greetingsAndWritingRequestsAreNeverSearched() {
        when(writer.chat(anyString(), anyList(), any())).thenReturn(Optional.of("Hello!"));

        assertThat(say("hi", null).kind()).isEqualTo(AssistantReply.Kind.CHAT);
        assertThat(say("help me write an email to a supplier", null).kind()).isEqualTo(AssistantReply.Kind.CHAT);
        assertThat(say("what can you do?", null).generated()).isFalse();
        verifyNoInteractions(index);
    }

    @Test
    void aFollowUpReadsTheSameFiguresAgain() {
        when(index.search(eq("and last month?"), any(), anyInt())).thenReturn(List.of());
        when(index.search(eq("sales today"), any(), anyInt()))
                .thenReturn(List.of(new KnowledgeIndex.Hit(catalog.find("data-sales").orElseThrow(), 0.7)));
        when(liveAnswers.answer("data-sales", "and last month?"))
                .thenReturn(new LiveAnswer.Result("Last month.", List.of()));

        AssistantReply reply = service.chat(new ChatRequest("and last month?", null,
                List.of(new ChatTurn(ChatTurn.Speaker.USER, "sales today"))));

        assertThat(reply.text()).isEqualTo("Last month.");
        verifyNoInteractions(writer);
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
