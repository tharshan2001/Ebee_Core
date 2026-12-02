package com.ebee.audit;

import com.ebee.AbstractIntegrationTest;
import com.ebee.audit.entity.AuditLog;
import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.enums.AuditCategory;
import com.ebee.audit.service.AuditLogService;
import com.ebee.export.dto.TableFile;
import com.ebee.export.service.ExportService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** The Activity page's filters and export, against a real database. */
class AuditActivityIntegrationTest extends AbstractIntegrationTest {

    @Autowired private AuditLogService audit;
    @Autowired private ExportService exports;

    private Page<AuditLog> page(AuditCategory category, String search, boolean includeGeneric) {
        return audit.getLogs(null, null, null, null, null, null, category, search, includeGeneric, 0, 50);
    }

    @Test
    void genericRowsAreFlaggedAndHiddenByDefault() {
        String tag = "acttest-" + UUID.randomUUID();
        UUID id = UUID.randomUUID();
        audit.recordGeneric(AuditAction.UPDATE, "Order", id, "Updated Order " + id + " " + tag);
        audit.record(AuditAction.STATUS_CHANGE, "Order", id, "Order moved to Delivered " + tag);

        assertThat(page(null, tag, true).getContent()).hasSize(2);
        Page<AuditLog> readable = page(null, tag, false);
        assertThat(readable.getContent()).hasSize(1);
        assertThat(readable.getContent().get(0).getSummary()).startsWith("Order moved");
        assertThat(readable.getContent().get(0).isGeneric()).isFalse();
    }

    @Test
    void categoryChipsSplitSecurityFromPeopleAndOrders() {
        String tag = "cat-" + UUID.randomUUID();
        UUID id = UUID.randomUUID();
        audit.record(AuditAction.LOGIN, "User", id, "Signed in " + tag);
        audit.record(AuditAction.CREATE, "User", id, "User created " + tag);
        audit.record(AuditAction.DELIVERY_STATUS_CHANGE, "Order", id, "Delivery changed " + tag);
        audit.record(AuditAction.COMMISSION_PAY, "Commission", id, "Commission paid " + tag);
        audit.record(AuditAction.CREATE, "Product", id, "Product created " + tag);

        assertThat(page(AuditCategory.SECURITY, tag, true).getContent()).extracting(AuditLog::getSummary)
                .containsExactly("Signed in " + tag);
        assertThat(page(AuditCategory.PEOPLE, tag, true).getContent()).extracting(AuditLog::getSummary)
                .containsExactly("User created " + tag);
        assertThat(page(AuditCategory.ORDERS, tag, true).getContent()).extracting(AuditLog::getSummary)
                .containsExactly("Delivery changed " + tag);
        assertThat(page(AuditCategory.MONEY, tag, true).getContent()).extracting(AuditLog::getSummary)
                .containsExactly("Commission paid " + tag);
        assertThat(page(AuditCategory.STOCK, tag, true).getContent()).extracting(AuditLog::getSummary)
                .containsExactly("Product created " + tag);
    }

    @Test
    void searchIsCaseInsensitiveAndTreatsPercentAsText() {
        String tag = "SeArCh-" + UUID.randomUUID();
        audit.record(AuditAction.CREATE, "Product", UUID.randomUUID(), "Created 100% cotton " + tag);
        assertThat(page(null, tag.toLowerCase(), true).getContent()).hasSize(1);
        assertThat(page(null, "100% cotton " + tag.toLowerCase(), true).getContent()).hasSize(1);
        assertThat(page(null, "%", true).getContent()).allMatch(l -> l.getSummary().contains("%"));
    }

    @Test
    void exportAppliesTheSameFilters() {
        String tag = "exp-" + UUID.randomUUID();
        UUID id = UUID.randomUUID();
        audit.recordGeneric(AuditAction.UPDATE, "Order", id, "Updated Order " + id + " " + tag);
        audit.record(AuditAction.COMMISSION_PAY, "Commission", id, "Commission paid " + tag);

        TableFile all = exports.activity(null, null, null, tag, true);
        assertThat(all.rows()).hasSize(2);
        TableFile money = exports.activity(null, null, "money", tag, false);
        assertThat(money.rows()).hasSize(1);
        assertThat(money.headers()).contains("What happened", "IP address");
        assertThat(exports.activity(null, null, "security", tag, true).rows()).isEmpty();
    }
}
