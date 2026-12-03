package com.ebee.assistant.service;

import com.ebee.assistant.config.AssistantProperties;
import com.ebee.assistant.dto.AssistantAskRequest;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.AssistantSuggestion;
import com.ebee.assistant.model.CatalogEntry;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantServiceTest {

    private final AssistantCatalog catalog = new AssistantCatalog(new ObjectMapper());
    private final SecurityService securityService = mock(SecurityService.class);
    private final KnowledgeIndex index = mock(KnowledgeIndex.class);
    private final AnswerWriter writer = mock(AnswerWriter.class);
    private final LiveAnswers liveAnswers = mock(LiveAnswers.class);
    private final AssistantService service = service(true);

    private AssistantService service(boolean enabled) {
        AssistantProperties properties = new AssistantProperties(enabled,
                new AssistantProperties.Retrieval("", 0.35), new AssistantProperties.Answer(Duration.ofSeconds(1), 8));
        return new AssistantService(catalog, index, writer, liveAnswers, properties, securityService);
    }

    private AssistantReply ask(String text) {
        return service.ask(new AssistantAskRequest(text, null));
    }

    private void retrieves(String... ids) {
        when(index.available()).thenReturn(true);
        when(index.search(anyString(), any(), anyInt())).thenAnswer(call -> {
            Predicate<CatalogEntry> visible = call.getArgument(1);
            return List.of(ids).stream().map(id -> catalog.find(id).orElseThrow()).filter(visible)
                    .map(entry -> new KnowledgeIndex.Hit(entry, 0.8)).toList();
        });
    }

    @Test
    void figuresComeFromEbeeAndNeverGoToTheModel() {
        retrieves("data-low-stock", "page-stock");
        when(liveAnswers.answer("data-low-stock", "what is running out?"))
                .thenReturn(new LiveAnswerStub().result("2 stock records are low."));

        AssistantReply reply = ask("what is running out?");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.DATA);
        assertThat(reply.text()).isEqualTo("2 stock records are low.");
        assertThat(reply.generated()).isFalse();
        verifyNoInteractions(writer);
    }

    @Test
    void anOrderNumberIsLookedUpWithoutSearching() {
        String question = "where is COLOMBO-D-20261203-001";
        when(liveAnswers.lookupFor(question)).thenReturn(Optional.of("data-order"));
        when(liveAnswers.answer("data-order", question)).thenReturn(new LiveAnswerStub().result("Order found."));

        assertThat(ask(question).text()).isEqualTo("Order found.");
        verifyNoInteractions(writer, index);
    }

    private static final class LiveAnswerStub {
        com.ebee.assistant.service.live.LiveAnswer.Result result(String summary) {
            return new com.ebee.assistant.service.live.LiveAnswer.Result(summary, List.of());
        }
    }

    @Test
    void askingToPurchaseOnlyOffersAFormWithTheNumbersFilledIn() {
        retrieves("action-purchase");

        AssistantReply reply = ask("prepare purchase of 500 kg from ABC at 850 per kg");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.PURCHASE);
        assertThat(reply.prefill().quantity()).isEqualByComparingTo("500");
        assertThat(reply.prefill().unitPrice()).isEqualByComparingTo("850");
        verifyNoInteractions(writer);
    }

    @Test
    void answersFromTheBestMatchAndOffersTheRest() {
        retrieves("guide-stock-transfer", "page-stock-transfers");
        when(writer.answer(anyString(), any())).thenReturn(Optional.of("It leaves when you press Dispatch."));

        AssistantReply reply = ask("when does stock leave?");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.GUIDE);
        assertThat(reply.generated()).isTrue();
        assertThat(reply.text()).isEqualTo("It leaves when you press Dispatch.");
        assertThat(reply.steps()).isNotEmpty();
        assertThat(reply.link().route()).isEqualTo("/stock-transfers");
        assertThat(reply.suggestions()).extracting(AssistantSuggestion::id).containsExactly("page-stock-transfers");
    }

    @Test
    void aPagesOwnGuideIsShownWhenBothAreFound() {
        retrieves("page-stock-transfers", "guide-stock-transfer");
        when(writer.answer(anyString(), any())).thenReturn(Optional.empty());

        AssistantReply reply = ask("when does stock leave during a transfer?");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.GUIDE);
        assertThat(reply.suggestions()).extracting(AssistantSuggestion::id).containsExactly("page-stock-transfers");
    }

    @Test
    void showsTheGuideAloneWhenTheModelGivesNothing() {
        retrieves("guide-expense");
        when(writer.answer(anyString(), any())).thenReturn(Optional.empty());

        AssistantReply reply = ask("expense approval");

        assertThat(reply.generated()).isFalse();
        assertThat(reply.text()).isEqualTo(catalog.find("guide-expense").orElseThrow().summary());
    }

    @Test
    void nothingRetrievedMeansTheModelIsNotAsked() {
        retrieves();

        AssistantReply reply = ask("tell me a joke");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        assertThat(reply.suggestions()).hasSize(AssistantService.STARTERS.size());
        verifyNoInteractions(writer);
    }

    @Test
    void saysSoWhenSearchIsNotSetUp() {
        assertThat(ask("expense").text()).startsWith("Search isn't set up");
    }

    @Test
    void superAdminPagesAreHiddenFromAdmins() {
        retrieves("page-ip-whitelist");
        assertThat(ask("ip whitelist").kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        assertThatThrownBy(() -> service.ask(new AssistantAskRequest(null, "page-ip-whitelist")))
                .isInstanceOf(ResourceNotFoundException.class);

        when(securityService.isSuperAdmin()).thenReturn(true);
        assertThat(ask("ip whitelist").link().route()).isEqualTo("/admin/ip-whitelist");
    }

    @Test
    void clickingASuggestionOpensThatEntryWithoutTheModel() {
        AssistantReply reply = service.ask(new AssistantAskRequest(null, "guide-commissions"));

        assertThat(reply.steps()).hasSize(4);
        assertThat(reply.generated()).isFalse();
        verifyNoInteractions(writer);
    }

    @Test
    void everyStarterAndGuideExists() {
        assertThat(service.home().suggestions()).hasSize(AssistantService.STARTERS.size());
        assertThat(catalog.all()).filteredOn(e -> e.type() == CatalogEntry.Type.GUIDE).hasSize(10);
    }

    @Test
    void switchedOffByDefault() {
        AssistantService off = service(false);

        assertThat(off.home().enabled()).isFalse();
        assertThatThrownBy(() -> off.ask(new AssistantAskRequest("orders", null)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void emptyQuestionIsRejected() {
        assertThatThrownBy(() -> ask("   ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void guideWithoutStepsFailsToLoad() {
        assertThatThrownBy(() -> AssistantCatalog.parseGuide("x.md", "---\nid: x\n---\nno steps"))
                .isInstanceOf(IllegalStateException.class);
    }
}
