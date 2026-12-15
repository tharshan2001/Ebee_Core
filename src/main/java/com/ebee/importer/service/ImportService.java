package com.ebee.importer.service;

import com.ebee.audit.enums.AuditAction;
import com.ebee.audit.service.AuditLogService;
import com.ebee.common.security.SecurityService;
import com.ebee.importer.entity.ImportJob;
import com.ebee.importer.repository.ImportJobRepository;
import com.ebee.inventory.service.InventoryAlertService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import jakarta.annotation.PreDestroy;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

/**
 * Import flow: read the file → check columns → validate every row → (dry run: stop here) →
 * apply in one transaction. Rows with problems block the import unless the caller asks to skip them.
 */
@Service
public class ImportService {

    private static final Logger log = LoggerFactory.getLogger(ImportService.class);
    static final int MAX_ERRORS_STORED = 200;
    /** Files up to this long are done within the request. */
    static final int INLINE_ROWS = 300;
    /** A check shows the file's rows back; a very long file shows its first rows and every row with a problem. */
    static final int MAX_ROWS_SHOWN = 2000;
    private static final RowImporter.Counts NOTHING = new RowImporter.Counts(0, 0, 0);

    private final Map<ImportType, RowImporter> importers = new EnumMap<>(ImportType.class);
    private final ImportApplier applier;
    private final ImportJobRepository jobRepository;
    private final SecurityService securityService;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;
    private final InventoryAlertService alertService;
    private final ImportRuns runs;
    /** One large import at a time: they are heavy, and two at once would only slow each other down. */
    private final ThreadPoolExecutor background = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(3), runnable -> {
                Thread thread = new Thread(runnable, "ebee-import");
                thread.setDaemon(true);
                return thread;
            });

    public ImportService(List<RowImporter> importers, ImportApplier applier, ImportJobRepository jobRepository,
                         SecurityService securityService, ObjectMapper objectMapper, AuditLogService auditLogService,
                         InventoryAlertService alertService, ImportRuns runs) {
        importers.forEach(i -> this.importers.put(i.type(), i));
        this.applier = applier;
        this.jobRepository = jobRepository;
        this.securityService = securityService;
        this.objectMapper = objectMapper;
        this.auditLogService = auditLogService;
        this.alertService = alertService;
        this.runs = runs;
    }

    @PreDestroy
    void stop() {
        background.shutdownNow();
    }

    /** A job still marked as running when the server starts was cut off by a restart. */
    @EventListener(ApplicationReadyEvent.class)
    void failInterrupted() {
        for (ImportJob job : jobRepository.findByStatus(ImportJob.Status.RUNNING)) {
            job.finishWith(ImportJob.Status.FAILED, 0, 0, 0, 1,
                    toJson(List.of(new RowError(0, null, "The server restarted before this import finished. Nothing was imported."))));
            jobRepository.save(job);
        }
    }

    public ImportResult run(ImportType type, MultipartFile file, boolean dryRun) throws IOException {
        return run(type, file, dryRun, false);
    }

    /** @param skipInvalid when applying, leave out rows with problems and import the others */
    public ImportResult run(ImportType type, MultipartFile file, boolean dryRun, boolean skipInvalid) throws IOException {
        TabularFileReader.Parsed parsed = read(file);
        return run(type, file.getOriginalFilename(), parsed, dryRun, skipInvalid);
    }

    private static TabularFileReader.Parsed read(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Upload a non-empty .csv or .xlsx file");
        }
        return TabularFileReader.read(file.getOriginalFilename(), file.getInputStream());
    }

    /**
     * Small files are done before this returns. A large one is read now and checked or applied in the background,
     * so the request is short whatever the size: the result is fetched with {@link #status}, and this returns
     * RUNNING with the job's id.
     */
    public ImportResult submit(ImportType type, MultipartFile file, boolean dryRun, boolean skipInvalid)
            throws IOException {
        TabularFileReader.Parsed parsed = read(file);
        String fileName = file.getOriginalFilename();
        int total = parsed.rows().size();
        if (total <= INLINE_ROWS) {
            return run(type, fileName, parsed, dryRun, skipInvalid);
        }
        ImportJob job = jobRepository.save(new ImportJob(type.name(), fileName, dryRun, ImportJob.Status.RUNNING, total,
                0, 0, 0, 0, null, securityService.getCurrentUserId()));
        ImportRuns.Run running = runs.start(job.getId(), total);
        Runnable work = () -> {
            try {
                runs.finish(running, work(type, fileName, parsed, dryRun, skipInvalid, job.getId(), running::processed));
            } catch (RuntimeException e) {
                log.error("Import {} of '{}' failed unexpectedly: {}", type, fileName, e.getMessage(), e);
                RowError error = new RowError(0, null, "Nothing was imported: " + e.getMessage());
                ImportResult failed = new ImportResult(job.getId(), type, dryRun, ImportJob.Status.FAILED, total, 0, 0, 0, 1,
                        List.of(error), List.of(), List.of(), total, List.of(), List.of(), 0, 0);
                markFailed(job.getId(), error);
                runs.finish(running, failed);
            }
        };
        try {
            background.execute(new DelegatingSecurityContextRunnable(work));
        } catch (RejectedExecutionException e) {
            jobRepository.deleteById(job.getId());
            throw new IllegalStateException("Other large imports are still running. Try again in a few minutes.");
        }
        return new ImportResult(job.getId(), type, dryRun, ImportJob.Status.RUNNING, total, 0, 0, 0, 0, List.of(), List.of(),
                List.of(), 0, List.of(), List.of(), 0, 0);
    }

    /** How a background import is getting on, or its result once it is done. */
    public ImportResult status(java.util.UUID id) {
        ImportRuns.Run run = runs.get(id);
        if (run != null && run.result() != null) {
            return run.result();
        }
        ImportJob job = jobRepository.findById(id)
                .orElseThrow(() -> new com.ebee.common.exception.ResourceNotFoundException("Import", "id", id));
        if (job.getStatus() == ImportJob.Status.RUNNING) {
            int done = run == null ? 0 : run.processed();
            return new ImportResult(id, ImportType.fromPath(job.getImportType()), job.isDryRun(), job.getStatus(),
                    job.getTotalRows(), 0, 0, 0, 0, List.of(), List.of(), List.of(), 0, List.of(), List.of(), 0, done);
        }
        // Finished earlier, and no longer held in memory: the counts and the first problems remain.
        return new ImportResult(id, ImportType.fromPath(job.getImportType()), job.isDryRun(), job.getStatus(),
                job.getTotalRows(), job.getCreatedCount(), job.getUpdatedCount(), job.getSkippedCount(),
                job.getErrorCount(), storedErrors(job), List.of(), List.of(), 0, List.of(), List.of(), 0,
                job.getTotalRows());
    }

    private List<RowError> storedErrors(ImportJob job) {
        if (job.getErrors() == null) {
            return List.of();
        }
        try {
            return objectMapper.readValue(job.getErrors(), new com.fasterxml.jackson.core.type.TypeReference<>() { });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private void markFailed(java.util.UUID id, RowError error) {
        jobRepository.findById(id).ifPresent(job -> {
            job.finishWith(ImportJob.Status.FAILED, 0, 0, 0, 1, toJson(List.of(error)));
            jobRepository.save(job);
        });
    }

    /** The rows that pass the checks together, and what applying them would do. */
    private record Checked(List<ImportRow> good, RowImporter.Counts counts, List<RowError> errors,
                           List<RowError> notices) {
    }

    /**
     * Checks the rows, then re-checks what is left after dropping the bad ones (rows are checked
     * against each other too) until the remainder is clean. {@code errors} has every dropped row's
     * problems; {@code notices} describes the first, complete pass.
     */
    private Checked check(RowImporter importer, List<ImportRow> rows) {
        List<RowError> errors = new ArrayList<>();
        List<RowError> notices = new ArrayList<>();
        List<ImportRow> good = rows;
        RowImporter.Counts counts = importer.validate(good, errors, notices);
        List<RowError> found = errors;
        while (!found.isEmpty()) {
            Set<Integer> bad = found.stream().map(RowError::row).collect(Collectors.toSet());
            List<ImportRow> rest = good.stream().filter(r -> !bad.contains(r.rowNumber())).toList();
            if (rest.isEmpty() || rest.size() == good.size()) {
                return new Checked(List.of(), NOTHING, errors, notices);
            }
            good = rest;
            found = new ArrayList<>();
            counts = importer.validate(good, found, new ArrayList<>());
            errors.addAll(found);
        }
        return new Checked(good, counts, errors, notices);
    }

    ImportResult run(ImportType type, String fileName, TabularFileReader.Parsed parsed, boolean dryRun,
                     boolean skipInvalid) {
        return work(type, fileName, parsed, dryRun, skipInvalid, null, done -> { });
    }

    /** @param jobId the job already recorded for this, when it runs in the background; null to record one at the end */
    private ImportResult work(ImportType type, String fileName, TabularFileReader.Parsed parsed, boolean dryRun,
                              boolean skipInvalid, java.util.UUID jobId, IntConsumer progress) {
        RowImporter importer = importers.get(type);
        if (importer == null) {
            throw new IllegalArgumentException("No importer for " + type);
        }
        // Problems with the file as a whole: nothing can be imported.
        List<RowError> fileErrors = new ArrayList<>();
        for (String col : type.requiredColumns()) {
            if (!parsed.headers().contains(col)) {
                fileErrors.add(new RowError(1, col, "column is missing (download the template for the expected headers)"));
            }
        }
        List<String> ignored = parsed.headers().stream()
                .filter(h -> !h.isBlank() && !type.allColumns().contains(h)).toList();
        if (parsed.rows().isEmpty() && fileErrors.isEmpty()) {
            fileErrors.add(new RowError(2, null, "the file has no data rows"));
        }
        int total = parsed.rows().size();
        Checked checked;
        try {
            checked = fileErrors.isEmpty()
                    ? check(importer, parsed.rows())
                    : new Checked(List.of(), NOTHING, fileErrors, List.of());
        } catch (RuntimeException e) {
            log.error("Import {} of '{}' could not be checked: {}", type, fileName, e.getMessage(), e);
            List<RowError> broken = List.of(new RowError(0, null,
                    "Nothing was imported: the file could not be checked. The server log has the details."));
            return finish(new Outcome(type, fileName, dryRun, total, total, broken, List.of(), ignored, parsed),
                    ImportJob.Status.FAILED, NOTHING, jobId);
        }
        int invalid = fileErrors.isEmpty() ? total - checked.good().size() : total;
        List<RowError> errors = new ArrayList<>(checked.errors());
        Outcome outcome = new Outcome(type, fileName, dryRun, total, invalid, errors, checked.notices(), ignored, parsed);

        if (dryRun) {
            return finish(outcome, errors.isEmpty() ? ImportJob.Status.VALID : ImportJob.Status.INVALID, checked.counts(), jobId);
        }
        if (checked.good().isEmpty() || (!errors.isEmpty() && !skipInvalid)) {
            return finish(outcome, ImportJob.Status.INVALID, NOTHING, jobId);
        }
        try {
            ImportApplier.Applied applied = applier.apply(importer, checked.good(), progress);
            summarise(type, fileName, applied);
            return finish(outcome, ImportJob.Status.APPLIED, applied.counts(), jobId);
        } catch (RuntimeException e) {
            log.warn("Import {} of '{}' failed and was rolled back: {}", type, fileName, e.getMessage());
            errors.add(new RowError(0, null, "Nothing was imported: " + e.getMessage()));
            return finish(outcome, ImportJob.Status.FAILED, NOTHING, jobId);
        }
    }

    /** One audit row and one low-stock message for the whole file, in place of one of each per record. */
    private void summarise(ImportType type, String fileName, ImportApplier.Applied applied) {
        try {
            RowImporter.Counts c = applied.counts();
            auditLogService.record(AuditAction.CREATE, "Import", null, "Imported " + type.name().toLowerCase().replace('_', ' ')
                    + " from '" + fileName + "': " + c.created() + " added, " + c.updated() + " updated");
            alertService.notifyLowStockSummary(applied.held().lowStock());
        } catch (RuntimeException e) {
            // The data is saved; failing to tell people about it must not fail the import.
            log.warn("Import of '{}' was saved, but its summary could not be recorded: {}", fileName, e.getMessage());
        }
    }

    private record Outcome(ImportType type, String fileName, boolean dryRun, int total, int invalidRows,
                           List<RowError> errors, List<RowError> notices, List<String> ignored,
                           TabularFileReader.Parsed parsed) {
    }

    private ImportResult finish(Outcome o, ImportJob.Status status, RowImporter.Counts counts, java.util.UUID jobId) {
        List<RowError> stored = o.errors().size() > MAX_ERRORS_STORED
                ? o.errors().subList(0, MAX_ERRORS_STORED) : o.errors();
        ImportJob job = jobId == null
                ? jobRepository.save(new ImportJob(o.type().name(), o.fileName(), o.dryRun(), status, o.total(),
                        counts.created(), counts.updated(), counts.skipped(), o.errors().size(), toJson(stored),
                        securityService.getCurrentUserId()))
                : recorded(jobId, status, counts, o.errors().size(), toJson(stored));
        // The file is echoed back only for the check, which is what the screen draws its table from.
        List<String> columns = o.dryRun()
                ? o.parsed().headers().stream().filter(h -> !h.isBlank()).distinct().toList() : List.of();
        List<ImportResult.PreviewRow> rows = o.dryRun() ? shown(o) : List.of();
        // Warn about the template's example row; it is valid data, so it is not an error.
        List<RowError> notices = new ArrayList<>(o.notices());
        int samples = 0;
        for (ImportRow row : o.parsed().rows()) {
            if (o.type().isSampleRow(row)) {
                samples++;
                notices.add(new RowError(row.rowNumber(), null, "this is the template's example row, not your data"));
            }
        }
        return new ImportResult(job.getId(), o.type(), o.dryRun(), status, o.total(), counts.created(),
                counts.updated(), counts.skipped(), o.errors().size(), o.errors(), notices, o.ignored(),
                o.invalidRows(), columns, rows, samples, o.total());
    }

    private ImportJob recorded(java.util.UUID id, ImportJob.Status status, RowImporter.Counts counts, int errorCount,
                               String errors) {
        ImportJob job = jobRepository.findById(id).orElseThrow();
        job.finishWith(status, counts.created(), counts.updated(), counts.skipped(), errorCount, errors);
        return jobRepository.save(job);
    }

    /** The rows a check shows back: all of them, or for a very long file the first ones and every one with a problem. */
    private List<ImportResult.PreviewRow> shown(Outcome o) {
        List<ImportRow> all = o.parsed().rows();
        if (all.size() <= MAX_ROWS_SHOWN) {
            return all.stream().map(r -> new ImportResult.PreviewRow(r.rowNumber(), r.values())).toList();
        }
        Set<Integer> flagged = new java.util.HashSet<>();
        o.errors().forEach(e -> flagged.add(e.row()));
        o.notices().forEach(e -> flagged.add(e.row()));
        int[] firstRows = {0};
        return all.stream().filter(r -> firstRows[0]++ < MAX_ROWS_SHOWN || flagged.contains(r.rowNumber()))
                .limit(MAX_ROWS_SHOWN * 2L)
                .map(r -> new ImportResult.PreviewRow(r.rowNumber(), r.values())).toList();
    }

    private String toJson(List<RowError> errors) {
        if (errors.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(errors);
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    @Transactional(readOnly = true)
    public Page<ImportJob> history(Pageable pageable) {
        return jobRepository.findAllByOrderByCreatedAtDesc(pageable);
    }
}
