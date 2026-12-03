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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssistantServiceTest {

    private final AssistantCatalog catalog = new AssistantCatalog(new ObjectMapper());
    private final SecurityService securityService = mock(SecurityService.class);
    private final AssistantService service = service(true);

    private AssistantService service(boolean enabled) {
        return new AssistantService(catalog, new AssistantMatcher(), new AssistantProperties(enabled), securityService);
    }

    private AssistantReply ask(String text) {
        return service.ask(new AssistantAskRequest(text, null));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            how do I place an order?                 | GUIDE | /orders/quick
            how do commissions get paid?             | GUIDE | /commissions
            how do I assign orders to a trip         | GUIDE | /trips
            how to record a customer payment         | GUIDE | /customer-money
            how do I receive a purchase order        | GUIDE | /purchase-orders
            how to adjust stock                      | GUIDE | /stock-adjustments
            explain stock transfer                   | GUIDE | /stock-transfers
            how is an expense approved?              | GUIDE | /expenses
            how do I close the month                 | GUIDE | /accounting
            how do I record a production run         | GUIDE | /production
            where do I add an expense?               | PAGE  | /expenses
            who owes us the most                     | PAGE  | /customer-money
            open live tracking                       | PAGE  | /tracking
            where are the suppliers                  | PAGE  | /suppliers
            show me the VAT page                     | PAGE  | /finance/vat
            where is database backup                 | PAGE  | /database-backup
            """)
    void answersCommonQuestions(String question, AssistantReply.Kind kind, String route) {
        AssistantReply reply = ask(question);

        assertThat(reply.kind()).as(reply.toString()).isEqualTo(kind);
        assertThat(reply.link().route()).isEqualTo(route);
    }

    @Test
    void aRequestToActSaysItCannot() {
        AssistantReply reply = ask("pay the agent commission");

        assertThat(reply.text()).startsWith("I can't do that for you yet");
    }

    @Test
    void unknownQuestionOffersStarters() {
        AssistantReply reply = ask("tell me a joke");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        assertThat(reply.link()).isNull();
        assertThat(reply.suggestions()).hasSize(AssistantService.STARTERS.size());
    }

    @Test
    void closeCallOffersChoicesInsteadOfGuessing() {
        AssistantReply reply = ask("agents drivers");

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.CHOICES);
        assertThat(reply.suggestions()).extracting(AssistantSuggestion::id).contains("page-agents", "page-drivers");
    }

    @Test
    void superAdminPagesAreHiddenFromAdmins() {
        assertThat(ask("where is the ip whitelist").kind()).isEqualTo(AssistantReply.Kind.UNKNOWN);
        assertThatThrownBy(() -> service.ask(new AssistantAskRequest(null, "page-ip-whitelist")))
                .isInstanceOf(ResourceNotFoundException.class);

        when(securityService.isSuperAdmin()).thenReturn(true);
        assertThat(ask("where is the ip whitelist").link().route()).isEqualTo("/admin/ip-whitelist");
    }

    @Test
    void clickingASuggestionOpensThatEntry() {
        AssistantReply reply = service.ask(new AssistantAskRequest(null, "guide-commissions"));

        assertThat(reply.kind()).isEqualTo(AssistantReply.Kind.GUIDE);
        assertThat(reply.steps()).hasSize(4);
        assertThat(reply.note()).contains("does not move money");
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
        assertThat(off.home().suggestions()).isEmpty();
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
