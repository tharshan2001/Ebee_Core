package com.ebee.assistant.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.assistant.dto.AssistantReply;
import com.ebee.assistant.dto.ChatRequest;
import com.ebee.assistant.dto.TaskState;
import com.ebee.assistant.enums.ActionStatus;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

/** Whole conversations against a real database: asked for, previewed, and done only on approval. */
@TestPropertySource(properties = "app.assistant.enabled=true")
class ChatTaskIntegrationTest extends AbstractIntegrationTest {

    @Autowired private TaskConversation conversation;
    @Autowired private AssistantService assistant;
    @Autowired private ActionService actions;
    @Autowired private CategoryService categories;
    @Autowired private JdbcTemplate jdbc;
    @MockBean private SecurityService securityService;

    private final UUID admin = UUID.randomUUID();
    private final String unique = admin.toString().substring(0, 8);
    private final String category = "Spices-" + unique;
    private final String supplier = "Supplier " + unique;
    private final String product = "Chilli " + unique;

    @BeforeEach
    void setUp() {
        jdbc.update("""
                INSERT INTO users (id, email, password, first_name, last_name, phone_number, role, status,
                                   created_at, updated_at)
                VALUES (?, ?, 'x', 'Test', 'Admin', ?, 'ADMIN', 'ACTIVE', now(), now())""",
                admin, unique + "@example.test", "07" + Math.abs(unique.hashCode() % 100_000_000));
        jdbc.update("INSERT INTO suppliers (id, name) VALUES (?, ?)", UUID.randomUUID(), supplier);
        CategoryRequest request = new CategoryRequest();
        request.setName(category);
        categories.createCategory(request);
        signInAs(admin);
    }

    private void signInAs(UUID userId) {
        when(securityService.getCurrentUserId()).thenReturn(userId);
    }

    private AssistantReply say(AssistantReply previous, String message) {
        return assistant.chat(new ChatRequest(message, previous.task()));
    }

    private int products() {
        return jdbc.queryForObject("SELECT count(*) FROM products WHERE name = ?", Integer.class, product);
    }

    private AssistantReply productPreview() {
        AssistantReply reply = conversation.start("action-add-product", "i wanna add product");
        assertThat(reply.text()).contains("What is the product called?");
        reply = say(reply, product);
        assertThat(reply.text()).contains("category");
        reply = say(reply, "nonsense");
        assertThat(reply.text()).contains("There's no category").contains("Choose one of");
        reply = say(reply, category);
        reply = say(reply, "450 rupees");
        assertThat(reply.text()).contains("cost");
        return say(reply, "skip");
    }

    @Test
    void addsAProductByAskingThenWaitingForApproval() {
        AssistantReply preview = productPreview();

        assertThat(preview.action().lines()).extracting(l -> l.value())
                .containsExactly(product, category, "LKR 450.00", "LKR 0.00");
        assertThat(products()).isZero();

        assertThat(actions.approve(preview.action().id()).status()).isEqualTo(ActionStatus.EXECUTED);
        assertThat(products()).isEqualTo(1);
        assertThatThrownBy(() -> actions.approve(preview.action().id())).hasMessageContaining("already been done");
        assertThat(products()).isEqualTo(1);
    }

    @Test
    void addsACustomerByAskingThenWaitingForApproval() {
        String phone = "07" + String.format("%08d", Math.abs(admin.hashCode() % 100_000_000));
        AssistantReply reply = conversation.start("action-add-customer", "i wanna add a customer");
        assertThat(reply.text()).contains("customer's name");
        reply = say(reply, "Kumar Perera");
        reply = say(reply, "12345");
        assertThat(reply.text()).contains("10 digits");
        reply = say(reply, phone);
        reply = say(reply, "Colombo");
        assertThat(reply.text()).contains("Invalid district").contains("Jaffna");
        reply = say(reply, "jaffna");
        reply = say(reply, "skip");
        reply = say(reply, "12 Test Road");

        assertThat(reply.action().lines()).extracting(l -> l.value())
                .containsExactly("Kumar Perera", phone, "Jaffna", "12 Test Road");
        assertThat(reply.action().note()).contains("welcome message");
        String count = "SELECT count(*) FROM customers WHERE phone_number = ?";
        assertThat(jdbc.queryForObject(count, Integer.class, phone)).isZero();

        actions.approve(reply.action().id());

        assertThat(jdbc.queryForObject(count, Integer.class, phone)).isEqualTo(1);
        AssistantReply again = conversation.start("action-add-customer", "add a customer");
        assertThat(say(say(again, "Other Person"), phone).text()).contains("already a customer");
    }

    @Test
    void addsACustomerWithOneName() {
        String phone = "07" + String.format("%08d", Math.abs((admin.hashCode() + 1) % 100_000_000));
        AssistantReply reply = conversation.start("action-add-customer", "add a customer");
        for (String answer : List.of("Kumar", phone, "Jaffna", "skip", "skip")) {
            reply = say(reply, answer);
        }
        assertThat(reply.action().lines()).extracting(l -> l.value()).containsExactly("Kumar", phone, "Jaffna");

        actions.approve(reply.action().id());

        assertThat(jdbc.queryForObject("SELECT last_name FROM customers WHERE phone_number = ?", String.class, phone)).isEmpty();
    }

    @Test
    void addsAnExpensePickingUpWhatWasAlreadySaid() {
        AssistantReply reply = conversation.start("action-add-expense", "add a fuel expense of 4,500 yesterday");
        assertThat(reply.text()).contains("What was it for?");

        reply = say(reply, "Van to Kilinochchi " + unique);

        assertThat(reply.action().lines()).extracting(l -> l.value()).containsExactly(
                "Petrol", "LKR 4,500.00", "Van to Kilinochchi " + unique, java.time.LocalDate.now().minusDays(1).toString());
        assertThat(reply.action().note()).contains("paid from", "default expense account");
        reply = say(reply, "change the amount to 5000");
        String saved = "SELECT count(*) FROM expenses WHERE description = ? AND amount = 5000";
        assertThat(jdbc.queryForObject(saved, Integer.class, "Van to Kilinochchi " + unique)).isZero();

        actions.approve(reply.action().id());

        assertThat(jdbc.queryForObject(saved, Integer.class, "Van to Kilinochchi " + unique)).isEqualTo(1);
    }

    @Test
    void expenseAnswersAreCheckedAsTheyComeIn() {
        AssistantReply reply = conversation.start("action-add-expense", "i wanna add an expense");
        reply = say(reply, "lunch");
        assertThat(reply.text()).contains("Choose one of").doesNotContain("Mileage");
        reply = say(reply, "mileage");
        assertThat(reply.text()).contains("can't save mileage");
        reply = say(reply, "parking");
        reply = say(reply, "200");
        reply = say(reply, "Market visit");
        reply = say(reply, "2999-01-01");
        assertThat(reply.text()).contains("future");
        reply = say(reply, "today");

        assertThat(reply.action().lines()).extracting(l -> l.value()).contains("Parking", "LKR 200.00");
    }

    @Test
    void addsASupplierAndTellsContactNameFromName() {
        String name = "Mills " + unique;
        AssistantReply reply = conversation.start("action-add-supplier", "i wanna add a supplier");
        reply = say(reply, supplier);
        assertThat(reply.text()).contains("already exists");
        reply = say(reply, name);
        reply = say(reply, "abc");
        assertThat(reply.text()).contains("isn't a phone number");
        reply = say(reply, "skip");
        reply = say(reply, "Ravi");
        reply = say(reply, "4 Mill Road");
        reply = say(reply, "Jaffna");
        reply = say(reply, "skip");
        reply = say(reply, "change the contact name to Kumar");

        assertThat(reply.action().lines()).extracting(l -> l.label() + "=" + l.value())
                .containsExactly("Name=" + name, "Contact=Kumar", "Address=4 Mill Road", "City=Jaffna");
        String count = "SELECT count(*) FROM suppliers WHERE name = ?";
        assertThat(jdbc.queryForObject(count, Integer.class, name)).isZero();

        actions.approve(reply.action().id());

        assertThat(jdbc.queryForObject(count, Integer.class, name)).isEqualTo(1);
    }

    @Test
    void aCancelledTaskIsPickedUpWhereItStopped() {
        AssistantReply reply = conversation.start("action-add-supplier", "create supplier");
        reply = say(reply, "Resumed " + unique);
        reply = say(reply, "skip");
        reply = say(reply, "Anton");
        reply = say(reply, "mannar Main street");
        assertThat(reply.task().asking()).isEqualTo("city");

        AssistantReply cancelled = conversation.cancel(reply.task());
        AssistantReply resumed = conversation.resume(cancelled.task(),
                TaskConversation.resumes("continue from there city is Mannar").orElseThrow());

        assertThat(resumed.task().paused()).isFalse();
        assertThat(resumed.task().values()).containsEntry("city", "Mannar")
                .containsEntry("address", "mannar Main street");
        assertThat(resumed.task().asking()).isEqualTo("district");
        // Words that name nothing are not taken as the answer.
        assertThat(conversation.resume(cancelled.task(), "tomorrow maybe").task().asking()).isEqualTo("city");
        // Naming the value in a plain answer works too.
        assertThat(say(reply, "city is Mannar").task().values()).containsEntry("city", "Mannar");
    }

    @Test
    void aCancelledPreviewComesBackAsANewOne() {
        AssistantReply preview = productPreview();
        AssistantReply cancelled = say(preview, "cancel");

        AssistantReply resumed = conversation.resume(cancelled.task(), "");

        assertThat(resumed.action().id()).isNotEqualTo(preview.action().id());
        assertThatThrownBy(() -> actions.approve(preview.action().id())).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aCorrectionReplacesThePreview() {
        AssistantReply first = productPreview();

        AssistantReply second = say(first, "actually make the price 480");

        assertThat(second.action().lines()).extracting(l -> l.value()).contains("LKR 480.00", product);
        assertThatThrownBy(() -> actions.approve(first.action().id())).hasMessageContaining("replaced");
        actions.approve(second.action().id());
        assertThat(jdbc.queryForObject("SELECT price FROM products WHERE name = ?", BigDecimal.class, product))
                .isEqualByComparingTo("480");
    }

    @Test
    void ordersFromASupplierThroughConversation() {
        actions.approve(productPreview().action().id());
        AssistantReply reply = conversation.start("action-purchase", "prepare a purchase of 500 kg at 850");
        assertThat(reply.text()).contains("supplier");
        reply = say(reply, supplier);
        reply = say(reply, product.toLowerCase());

        assertThat(reply.action().lines()).extracting(l -> l.value()).contains("LKR 425,000.00");
        actions.approve(reply.action().id());
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM purchase_orders p JOIN suppliers s ON s.id = p.supplier_id
                 WHERE s.name = ? AND coalesce(p.paid_amount, 0) = 0""", Integer.class, supplier)).isEqualTo(1);
    }

    @Test
    void cancellingRejectingAndStrangersChangeNothing() {
        AssistantReply cancelled = productPreview();
        assertThat(say(cancelled, "cancel").task().paused()).isTrue();
        assertThatThrownBy(() -> actions.approve(cancelled.action().id())).isInstanceOf(IllegalStateException.class);

        UUID mine = productPreview().action().id();
        signInAs(UUID.randomUUID());
        assertThatThrownBy(() -> actions.approve(mine)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(products()).isZero();
    }

    @Test
    void simultaneousApprovalsDoItOnce() throws Exception {
        UUID id = productPreview().action().id();
        Callable<Boolean> approve = () -> {
            try {
                actions.approve(id);
                return true;
            } catch (IllegalStateException e) {
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            pool.invokeAll(List.of(approve, approve, approve, approve));
        }
        assertThat(products()).isEqualTo(1);
    }

    @Test
    void aTamperedTaskIsCheckedAgain() {
        TaskState forged = new TaskState("action-purchase",
                java.util.Map.of("supplierId", "x", "productId", "y", "quantity", "1", "price", "1",
                        "supplier", "a", "product", "b"), null, null);

        assertThat(conversation.carryOn(forged, "change the quantity to 2").action()).isNull();
    }
}
