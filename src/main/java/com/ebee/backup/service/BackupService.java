package com.ebee.backup.service;

import com.ebee.common.config.AppProperties;
import com.ebee.common.exception.ResourceNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
@Slf4j
public class BackupService {

    private final BackupAuditRecorder auditRecorder;
    private final AppProperties appProperties;
    private final DataSourceProperties dataSourceProperties;

    public BackupService(BackupAuditRecorder auditRecorder,
                         AppProperties appProperties,
                         DataSourceProperties dataSourceProperties) {
        this.auditRecorder = auditRecorder;
        this.appProperties = appProperties;
        this.dataSourceProperties = dataSourceProperties;
    }

    private String getBackupDir() {
        String dir = appProperties.getBackup().getDir();
        return dir != null && !dir.isBlank() ? dir : System.getProperty("user.dir") + "/backups";
    }

    public List<Map<String, Object>> listBackups() {
        File dir = new File(getBackupDir());
        if (!dir.exists()) {
            dir.mkdirs();
            return Collections.emptyList();
        }

        File[] files = dir.listFiles((d, name) -> name.endsWith(".dump"));
        if (files == null) return Collections.emptyList();

        List<Map<String, Object>> result = new ArrayList<>();
        for (File f : files) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", f.getName());
            entry.put("size", f.length());
            entry.put("lastModified", f.lastModified());
            result.add(entry);
        }
        result.sort((a, b) -> ((String) b.get("name")).compareTo((String) a.get("name")));
        return result;
    }

    static final String NIGHTLY_PREFIX = "ebee_nightly_";

    /** The night's dump, then clears nightly ones older than {@code keepDays}. Never touches any other file. */
    public void nightlyBackup(int keepDays) {
        createBackup(NIGHTLY_PREFIX);
        long oldest = System.currentTimeMillis() - java.time.Duration.ofDays(Math.max(1, keepDays)).toMillis();
        File[] old = new File(getBackupDir()).listFiles((dir, name) -> name.startsWith(NIGHTLY_PREFIX) && name.endsWith(".dump"));
        for (File file : old == null ? new File[0] : old) {
            if (file.lastModified() < oldest && !file.delete()) {
                log.warn("Could not delete the old backup {}", file.getName());
            }
        }
    }

    public Map<String, Object> createBackup() {
        return createBackup("ebee_db_");
    }

    private Map<String, Object> createBackup(String prefix) {
        ensureDir();
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        String filename = prefix + timestamp + ".dump";
        Path filePath = Paths.get(getBackupDir(), filename);

        Map<String, String> db = parseDbUrl();

        List<String> cmd = List.of(
                "pg_dump",
                "-h", db.get("host"),
                "-p", db.get("port"),
                "-U", db.get("user"),
                "-d", db.get("name"),
                "-Fc", "--no-owner",
                "-f", filePath.toString()
        );

        try {
            ProcessResult dump = exec(cmd, Map.of("PGPASSWORD", db.get("password")));
            if (dump.exitCode() != 0) {
                Files.deleteIfExists(filePath);
                throw new RuntimeException("pg_dump failed (exit " + dump.exitCode() + "):\n" + dump.output());
            }

            if (!verifyDump(filePath.toString())) {
                Files.deleteIfExists(filePath);
                throw new RuntimeException("Backup verification failed — file is corrupt");
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("name", filename);
            result.put("size", Files.size(filePath));
            result.put("path", filePath.toAbsolutePath().toString());
            result.put("verified", true);
            if (!NIGHTLY_PREFIX.equals(prefix)) {
                auditRecorder.recordCreate(filename); // the audit names a person, and nobody asked for the nightly one
            }
            return result;
        } catch (IOException | InterruptedException e) {
            throw new RuntimeException("Backup failed: " + e.getMessage(), e);
        }
    }

    public boolean verifyDump(String filePath) {
        try {
            ProcessResult listing = exec(List.of("pg_restore", "-l", filePath), Map.of());
            if (listing.exitCode() != 0) {
                log.error("pg_restore -l failed for {}:\n{}", filePath, listing.output());
            }
            return listing.exitCode() == 0;
        } catch (IOException | InterruptedException e) {
            log.error("Failed to verify dump: {}", e.getMessage());
            return false;
        }
    }

    public Map<String, Object> restore(String filename) {
        Path dumpPath = resolveSafePath(filename);

        if (!Files.exists(dumpPath)) {
            throw new ResourceNotFoundException("Backup file not found: " + filename);
        }

        if (!verifyDump(dumpPath.toString())) {
            throw new IllegalArgumentException("Dump file is invalid or corrupt: " + filename);
        }

        Map<String, Object> preBackup = createBackup();
        log.info("Pre-restore auto-backup created: {}", preBackup.get("name"));

        Map<String, String> db = parseDbUrl();
        Map<String, String> env = Map.of("PGPASSWORD", db.get("password"));
        String live = db.get("name");
        long stamp = System.currentTimeMillis();
        String staging = live + "_restore_" + stamp;
        String previous = live + "_previous_" + stamp;

        try {
            loadIntoNewDatabase(db, env, dumpPath, staging);
            swapIn(db, env, live, staging, previous);
        } catch (IOException | InterruptedException | RuntimeException e) {
            log.error("Restore of {} failed: {}", filename, e.getMessage(), e);
            dropQuietly(db, env, staging);
            throw new IllegalStateException("The restore failed and the database was not changed. "
                    + "The server log has the details.", e);
        }
        dropQuietly(db, env, previous);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("restoredFrom", filename);
        result.put("preRestoreBackup", preBackup.get("name"));

        auditRecorder.recordRestore(filename, (String) preBackup.get("name"));

        return result;
    }

    private void loadIntoNewDatabase(Map<String, String> db, Map<String, String> env, Path dumpPath, String staging)
            throws IOException, InterruptedException {
        runProcess("createdb", List.of("createdb",
                "-h", db.get("host"), "-p", db.get("port"), "-U", db.get("user"), staging), env);
        runProcess("restore", List.of("pg_restore",
                "-h", db.get("host"), "-p", db.get("port"), "-U", db.get("user"), "-d", staging,
                "--exit-on-error", "--no-owner", dumpPath.toString()), env);
    }

    /** Renames the loaded database into place. Both renames are one transaction, so there is always a live one. */
    private void swapIn(Map<String, String> db, Map<String, String> env, String live, String staging,
                        String previous) throws IOException, InterruptedException {
        try {
            runSql(db, env, "ALTER DATABASE \"" + live + "\" WITH ALLOW_CONNECTIONS false");
            runSql(db, env, "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = '" + live + "'");
            runSql(db, env, "ALTER DATABASE \"" + live + "\" RENAME TO \"" + previous + "\"; "
                    + "ALTER DATABASE \"" + staging + "\" RENAME TO \"" + live + "\"");
        } catch (IOException | InterruptedException | RuntimeException e) {
            runSql(db, env, "ALTER DATABASE \"" + live + "\" WITH ALLOW_CONNECTIONS true");
            throw e;
        }
    }

    private void runSql(Map<String, String> db, Map<String, String> env, String sql)
            throws IOException, InterruptedException {
        runProcess("psql", List.of("psql",
                "-h", db.get("host"), "-p", db.get("port"), "-U", db.get("user"), "-d", "postgres",
                "-v", "ON_ERROR_STOP=1", "-c", sql), env);
    }

    private void dropQuietly(Map<String, String> db, Map<String, String> env, String name) {
        try {
            runSql(db, env, "DROP DATABASE IF EXISTS \"" + name + "\" WITH (FORCE)");
        } catch (IOException | InterruptedException | RuntimeException e) {
            log.warn("Could not drop the database {}; remove it by hand: {}", name, e.getMessage());
        }
    }

    public Map<String, Object> uploadBackup(MultipartFile file) {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded file is empty");
        }

        ensureDir();
        String filename = file.getOriginalFilename();
        if (filename == null || filename.isBlank()) {
            filename = "uploaded_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".dump";
        }
        if (filename.contains("/") || filename.contains("\\")) {
            throw new IllegalArgumentException("The file name must not contain folders: " + filename);
        }
        if (!filename.endsWith(".dump")) {
            filename = filename + ".dump";
        }

        Path target = Paths.get(getBackupDir(), filename);
        int counter = 1;
        while (Files.exists(target)) {
            String base = filename.contains(".") ? filename.substring(0, filename.lastIndexOf('.')) : filename;
            String ext = filename.contains(".") ? filename.substring(filename.lastIndexOf('.')) : "";
            target = Paths.get(getBackupDir(), base + "_" + counter + ext);
            counter++;
        }

        try {
            Files.copy(file.getInputStream(), target, StandardCopyOption.REPLACE_EXISTING);
            boolean valid = verifyDump(target.toString());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("name", target.getFileName().toString());
            result.put("size", Files.size(target));
            result.put("verified", valid);
            auditRecorder.recordUpload(target.getFileName().toString(),
                    valid ? null : "Verification failed");
            if (!valid) {
                Files.delete(target);
                throw new IllegalArgumentException("This file is not a valid database backup, so it was not kept");
            }
            return result;
        } catch (IOException e) {
            throw new RuntimeException("Failed to upload backup: " + e.getMessage(), e);
        }
    }

    public Path getBackupFile(String filename) {
        Path path = resolveSafePath(filename);
        if (!Files.exists(path)) {
            throw new ResourceNotFoundException("Backup file not found: " + filename);
        }
        return path;
    }

    private Path resolveSafePath(String filename) {
        Path base = Paths.get(getBackupDir()).normalize().toAbsolutePath();
        Path resolved = base.resolve(filename).normalize().toAbsolutePath();
        if (!resolved.startsWith(base)) {
            throw new SecurityException("Invalid path traversal: " + filename);
        }
        return resolved;
    }

    private Map<String, String> parseDbUrl() {
        String jdbcUrl = dataSourceProperties.getUrl();
        String withoutPrefix = jdbcUrl.substring("jdbc:postgresql://".length());
        int slashIndex = withoutPrefix.indexOf('/');
        String hostPort = (slashIndex > 0) ? withoutPrefix.substring(0, slashIndex) : withoutPrefix;
        String dbName = (slashIndex > 0) ? withoutPrefix.substring(slashIndex + 1) : "ebee_db";

        int colonIndex = hostPort.indexOf(':');
        String host = (colonIndex > 0) ? hostPort.substring(0, colonIndex) : hostPort;
        String port = (colonIndex > 0) ? hostPort.substring(colonIndex + 1) : "5432";

        if (dbName.contains("?")) {
            dbName = dbName.substring(0, dbName.indexOf('?'));
        }

        Map<String, String> result = new LinkedHashMap<>();
        result.put("host", host);
        result.put("port", port);
        result.put("name", dbName);
        result.put("user", dataSourceProperties.getUsername());
        result.put("password", dataSourceProperties.getPassword() != null ? dataSourceProperties.getPassword() : "");
        return result;
    }

    private void runProcess(String label, List<String> command, Map<String, String> env)
            throws IOException, InterruptedException {
        log.debug("Running {}: {}", label, String.join(" ", command));
        ProcessResult result = exec(command, env);

        if (result.exitCode() != 0) {
            log.error("{} failed (exit {}):\n{}", label, result.exitCode(), result.output());
            throw new RuntimeException(label + " failed with exit code " + result.exitCode());
        }
        log.debug("{} completed successfully", label);
    }

    record ProcessResult(int exitCode, String output) {
    }

    /** Output is read before waiting: a tool blocks for ever once an unread pipe fills. */
    ProcessResult exec(List<String> command, Map<String, String> env) throws IOException, InterruptedException {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.environment().putAll(env);
        pb.redirectErrorStream(true);
        Process process = pb.start();
        String output = readOutput(process);
        return new ProcessResult(process.waitFor(), output);
    }

    private String readOutput(Process process) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        }
    }

    private void ensureDir() {
        File dir = new File(getBackupDir());
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }
}
