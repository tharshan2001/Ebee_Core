package com.ebee.common.bulk;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class BulkRunTest {

    @Test
    void holdsThingsBackOnlyWhileOpen() {
        assertThat(BulkRun.active()).isFalse();
        UUID inventory = UUID.randomUUID();
        BulkRun.lowStock(inventory, "ignored: no run is open");

        try (BulkRun run = BulkRun.begin()) {
            assertThat(BulkRun.active()).isTrue();
            BulkRun.auditRowSkipped();
            BulkRun.auditRowSkipped();
            BulkRun.lowStock(inventory, "Oil");
            BulkRun.lowStock(inventory, "Oil");

            assertThat(run.summary().auditRowsSkipped()).isEqualTo(2);
            assertThat(run.summary().lowStock()).containsOnlyKeys(inventory);
        }
        assertThat(BulkRun.active()).isFalse();
    }

    @Test
    void aRunOpenedInsideAnotherSharesItAndDoesNotCloseIt() {
        try (BulkRun outer = BulkRun.begin()) {
            try (BulkRun inner = BulkRun.begin()) {
                BulkRun.auditRowSkipped();
                assertThat(inner.summary().auditRowsSkipped()).isEqualTo(1);
            }
            assertThat(BulkRun.active()).isTrue();
            assertThat(outer.summary().auditRowsSkipped()).isEqualTo(1);
        }
        assertThat(BulkRun.active()).isFalse();
    }
}
