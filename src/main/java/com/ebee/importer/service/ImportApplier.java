package com.ebee.importer.service;

import com.ebee.common.bulk.BulkRun;
import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Applies a validated file in one transaction: every row, or none if anything fails. The rows go in chunks, and
 * the session is emptied after each, so a file of any length costs the same per row: without that, every save
 * checks all the records already held for changes, and the time grows with the square of the length.
 */
@Component
public class ImportApplier {

    static final int CHUNK = 250;

    /** What applying did, and what was held back for one summary. */
    public record Applied(RowImporter.Counts counts, BulkRun.Summary held) {
    }

    private final EntityManager entityManager;

    public ImportApplier(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Transactional
    public Applied apply(RowImporter importer, List<ImportRow> rows) {
        return apply(importer, rows, done -> { });
    }

    /** @param progress told how many rows are done, after each chunk */
    @Transactional
    public Applied apply(RowImporter importer, List<ImportRow> rows, java.util.function.IntConsumer progress) {
        try (BulkRun run = BulkRun.begin()) {
            int created = 0;
            int updated = 0;
            int skipped = 0;
            for (int from = 0; from < rows.size(); from += CHUNK) {
                RowImporter.Counts done = importer.apply(rows.subList(from, Math.min(from + CHUNK, rows.size())));
                created += done.created();
                updated += done.updated();
                skipped += done.skipped();
                entityManager.flush();
                entityManager.clear();
                progress.accept(Math.min(from + CHUNK, rows.size()));
            }
            return new Applied(new RowImporter.Counts(created, updated, skipped), run.summary());
        }
    }
}
