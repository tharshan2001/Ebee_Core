package com.ebee.importer.service;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Imports that are running in the background, and the results of those that just finished. A result stays for
 * a while so the screen can fetch it; the database keeps the counts and problems after that. Held in memory, so
 * a restart loses the table of rows shown for a check, but not the history.
 */
@Component
public class ImportRuns {

    private static final Duration KEPT = Duration.ofMinutes(45);
    private static final int MOST_KEPT = 20;

    /** One import being worked on, or just done. */
    public static final class Run {
        private final UUID id;
        private final int total;
        private final AtomicInteger processed = new AtomicInteger();
        private volatile ImportResult result;
        private volatile Instant finished;

        private Run(UUID id, int total) {
            this.id = id;
            this.total = total;
        }

        public UUID id() { return id; }
        public int total() { return total; }
        public int processed() { return processed.get(); }
        public void processed(int rows) { processed.set(rows); }
        public ImportResult result() { return result; }
    }

    private final Map<UUID, Run> runs = new ConcurrentHashMap<>();

    public Run start(UUID id, int total) {
        evict();
        Run run = new Run(id, total);
        runs.put(id, run);
        return run;
    }

    public void finish(Run run, ImportResult result) {
        run.result = result;
        run.finished = Instant.now();
    }

    public Run get(UUID id) {
        return runs.get(id);
    }

    private void evict() {
        Instant old = Instant.now().minus(KEPT);
        runs.values().removeIf(r -> r.finished != null && r.finished.isBefore(old));
        if (runs.size() > MOST_KEPT) {
            runs.values().stream().filter(r -> r.finished != null)
                    .sorted((a, b) -> a.finished.compareTo(b.finished))
                    .limit(runs.size() - MOST_KEPT).forEach(r -> runs.remove(r.id));
        }
    }
}
