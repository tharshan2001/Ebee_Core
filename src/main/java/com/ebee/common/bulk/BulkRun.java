package com.ebee.common.bulk;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Marks work on this thread as one bulk operation, such as a file import. While it is open, things that would
 * happen once per record are held back and summarised, because thousands of them swamp the audit log, the
 * notification queue and the people being notified: a low-stock alert for every product just created, or an audit
 * row for every row saved. {@link #close()} must run, so use try-with-resources.
 */
public final class BulkRun implements AutoCloseable {

    private static final ThreadLocal<BulkRun> CURRENT = new ThreadLocal<>();

    /** What was held back. */
    public record Summary(int auditRowsSkipped, Map<UUID, String> lowStock) {
    }

    private final Map<UUID, String> lowStock = new LinkedHashMap<>();
    private int auditRowsSkipped;
    private final boolean outermost;

    private BulkRun(boolean outermost) {
        this.outermost = outermost;
    }

    /** Opens a bulk run, or joins the one already open on this thread. */
    public static BulkRun begin() {
        BulkRun open = CURRENT.get();
        if (open != null) {
            BulkRun inner = new BulkRun(false);
            inner.parent = open;
            return inner;
        }
        BulkRun run = new BulkRun(true);
        CURRENT.set(run);
        return run;
    }

    private BulkRun parent;

    public static boolean active() {
        return CURRENT.get() != null;
    }

    /** One audit row that would have been written for a single record. */
    public static void auditRowSkipped() {
        BulkRun run = CURRENT.get();
        if (run != null) {
            run.auditRowsSkipped++;
        }
    }

    /** A product at or below its reorder level; told once, with the others, when the run ends. */
    public static void lowStock(UUID inventoryId, String productName) {
        BulkRun run = CURRENT.get();
        if (run != null) {
            run.lowStock.put(inventoryId, productName);
        }
    }

    public Summary summary() {
        BulkRun target = parent != null ? parent : this;
        return new Summary(target.auditRowsSkipped, Map.copyOf(target.lowStock));
    }

    @Override
    public void close() {
        if (outermost) {
            CURRENT.remove();
        }
    }
}
