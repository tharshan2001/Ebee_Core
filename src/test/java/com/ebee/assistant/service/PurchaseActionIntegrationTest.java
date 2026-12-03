package com.ebee.assistant.service;

import com.ebee.AbstractIntegrationTest;
import com.ebee.assistant.dto.PurchaseDraft;
import com.ebee.assistant.dto.PurchasePreview;
import com.ebee.assistant.enums.ActionStatus;
import com.ebee.category.dto.CategoryRequest;
import com.ebee.category.service.CategoryService;
import com.ebee.common.exception.ResourceNotFoundException;
import com.ebee.common.security.SecurityService;
import com.ebee.product.dto.ProductRequest;
import com.ebee.product.service.ProductService;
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

/** Purchase approval against a real database: nothing is created without approval, and never twice. */
@TestPropertySource(properties = "app.assistant.enabled=true")
class PurchaseActionIntegrationTest extends AbstractIntegrationTest {

    @Autowired private PurchaseActionService actions;
    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private JdbcTemplate jdbc;
    @MockBean private SecurityService securityService;

    private final UUID admin = UUID.randomUUID();
    private final UUID supplier = UUID.randomUUID();
    private UUID product;

    @BeforeEach
    void setUp() {
        String unique = admin.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO users (id, email, password, first_name, last_name, phone_number, role, status,
                                   created_at, updated_at)
                VALUES (?, ?, 'x', 'Test', 'Admin', ?, 'ADMIN', 'ACTIVE', now(), now())""",
                admin, unique + "@example.test", "07" + Math.abs(unique.hashCode() % 100_000_000));
        jdbc.update("INSERT INTO suppliers (id, name) VALUES (?, ?)", supplier, "Test Supplier " + unique);
        CategoryRequest category = new CategoryRequest();
        category.setName("Cat-" + unique);
        ProductRequest request = new ProductRequest();
        request.setName("Item " + unique);
        request.setCategory(categories.createCategory(category).getName());
        request.setPrice(new BigDecimal("900"));
        product = products.createProduct(request).getId();
        signInAs(admin);
    }

    private void signInAs(UUID userId) {
        when(securityService.getCurrentUserId()).thenReturn(userId);
    }

    private PurchasePreview prepare() {
        return actions.prepare(new PurchaseDraft(supplier, product, new BigDecimal("500"), new BigDecimal("850")));
    }

    private int orders() {
        return jdbc.queryForObject("SELECT count(*) FROM purchase_orders WHERE supplier_id = ?", Integer.class, supplier);
    }

    @Test
    void preparingCreatesNoOrder() {
        PurchasePreview preview = prepare();

        assertThat(preview.total()).isEqualByComparingTo("425000.00");
        assertThat(orders()).isZero();
    }

    @Test
    void approvingCreatesOneUnpaidOrderAndMovesNoStock() {
        PurchasePreview done = actions.approve(prepare().id());

        assertThat(done.status()).isEqualTo(ActionStatus.EXECUTED);
        assertThat(done.purchaseOrderNumber()).isNotBlank();
        assertThat(orders()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT total_amount FROM purchase_orders WHERE id = ?",
                BigDecimal.class, done.purchaseOrderId())).isEqualByComparingTo(done.total());
        assertThat(jdbc.queryForObject("SELECT coalesce(paid_amount, 0) FROM purchase_orders WHERE id = ?",
                BigDecimal.class, done.purchaseOrderId())).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(quantity), 0) FROM inventory WHERE product_id = ?",
                BigDecimal.class, product)).isEqualByComparingTo("0");
        assertThatThrownBy(() -> actions.approve(done.id())).hasMessageContaining("already been created");
        assertThat(orders()).isEqualTo(1);
    }

    @Test
    void simultaneousApprovalsCreateOneOrder() throws Exception {
        UUID id = prepare().id();
        Callable<Boolean> approve = () -> {
            try {
                actions.approve(id);
                return true;
            } catch (IllegalStateException e) {
                return false;
            }
        };
        try (var pool = Executors.newFixedThreadPool(4)) {
            long won = pool.invokeAll(List.of(approve, approve, approve, approve)).stream()
                    .filter(result -> {
                        try {
                            return result.get();
                        } catch (Exception e) {
                            throw new AssertionError(e);
                        }
                    }).count();
            assertThat(won).isEqualTo(1);
        }
        assertThat(orders()).isEqualTo(1);
    }

    @Test
    void rejectedExpiredAndOtherPeoplesPreviewsCreateNothing() {
        UUID rejected = prepare().id();
        actions.reject(rejected);
        assertThatThrownBy(() -> actions.approve(rejected)).hasMessageContaining("rejected");

        UUID expired = prepare().id();
        jdbc.update("UPDATE assistant_purchase_actions SET expires_at = now() - interval '1 day' WHERE id = ?", expired);
        assertThatThrownBy(() -> actions.approve(expired)).hasMessageContaining("expired");

        UUID mine = prepare().id();
        signInAs(UUID.randomUUID());
        assertThatThrownBy(() -> actions.approve(mine)).isInstanceOf(ResourceNotFoundException.class);
        assertThat(orders()).isZero();
    }

    @Test
    void aFailedApprovalLeavesThePreviewWaiting() {
        UUID id = prepare().id();
        jdbc.update("UPDATE suppliers SET is_active = false WHERE id = ?", supplier);

        assertThatThrownBy(() -> actions.approve(id)).hasMessageContaining("not an active supplier");
        assertThat(orders()).isZero();

        jdbc.update("UPDATE suppliers SET is_active = true WHERE id = ?", supplier);
        assertThat(actions.approve(id).status()).isEqualTo(ActionStatus.EXECUTED);
    }
}
