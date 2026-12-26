package com.ebee.backup.service;

import com.ebee.common.config.AppProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BackupRestoreTest {

    @TempDir Path backups;

    private final List<String> commands = new ArrayList<>();
    private String failing = "nothing";
    private BackupService service;

    @BeforeEach
    void setUp() throws IOException {
        AppProperties properties = mock(AppProperties.class, RETURNS_DEEP_STUBS);
        when(properties.getBackup().getDir()).thenReturn(backups.toString());
        DataSourceProperties database = new DataSourceProperties();
        database.setUrl("jdbc:postgresql://localhost:5432/shop");
        database.setUsername("shop");
        database.setPassword("secret");
        Files.writeString(backups.resolve("old.dump"), "dump");

        // Stands in for the PostgreSQL tools: records each command and fails the one asked for.
        service = new BackupService(mock(BackupAuditRecorder.class), properties, database) {
            @Override
            ProcessResult exec(List<String> command, Map<String, String> env) throws IOException {
                String line = String.join(" ", command);
                commands.add(line);
                int file = command.indexOf("-f");
                if (command.get(0).equals("pg_dump")) {
                    Files.writeString(Path.of(command.get(file + 1)), "dump");
                }
                return new ProcessResult(line.matches(failing) ? 1 : 0, "");
            }
        };
    }

    private List<String> changesToTheLiveDatabase() {
        return commands.stream()
                .filter(c -> c.matches(".*(DROP DATABASE|ALTER DATABASE)[^;]*\"shop\".*")
                        || c.matches("(pg_restore|createdb|dropdb) .*-d shop .*")
                        || c.matches("createdb .* shop"))
                .toList();
    }

    @Test
    void aRestoreThatFailsLeavesTheLiveDatabaseAlone() {
        failing = "pg_restore .*--exit-on-error.*";

        assertThatThrownBy(() -> service.restore("old.dump"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("was not changed");
        assertThat(changesToTheLiveDatabase()).isEmpty();
    }

    @Test
    void theLiveDatabaseIsSwappedOnlyAfterTheBackupHasLoaded() {
        service.restore("old.dump");

        int loaded = indexOf("pg_restore .*--exit-on-error.*old.dump");
        int swapped = indexOf(".*ALTER DATABASE \"shop\" RENAME TO.*RENAME TO \"shop\".*");
        assertThat(loaded).isNotNegative();
        assertThat(swapped).isGreaterThan(loaded);
    }

    @Test
    void ifTheSwapFailsTheLiveDatabaseTakesConnectionsAgain() {
        failing = ".*RENAME TO.*";

        assertThatThrownBy(() -> service.restore("old.dump"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(commands).anyMatch(c -> c.contains("\"shop\" WITH ALLOW_CONNECTIONS true"));
    }

    @Test
    void aLargeAmountOfToolOutputDoesNotHang() {
        BackupService real = new BackupService(mock(BackupAuditRecorder.class),
                mock(AppProperties.class), new DataSourceProperties());

        assertTimeoutPreemptively(Duration.ofSeconds(30), () -> {
            var result = real.exec(List.of("sh", "-c",
                    "head -c 1000000 /dev/zero; head -c 1000000 /dev/zero >&2"), Map.of());
            assertThat(result.exitCode()).isZero();
        });
    }

    private int indexOf(String regex) {
        for (int i = 0; i < commands.size(); i++) {
            if (commands.get(i).matches(regex)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void theNightlyBackupClearsOnlyOldNightlyOnes() throws IOException {
        var longAgo = java.nio.file.attribute.FileTime.from(java.time.Instant.now().minus(Duration.ofDays(20)));
        for (String name : List.of("ebee_nightly_20260101_013000.dump", "ebee_db_20260101_100000.dump", "old.dump")) {
            Files.writeString(backups.resolve(name), "dump");
            Files.setLastModifiedTime(backups.resolve(name), longAgo);
        }
        Files.writeString(backups.resolve("ebee_nightly_20990101_013000.dump"), "dump");

        service.nightlyBackup(14);

        assertThat(backups.resolve("ebee_nightly_20260101_013000.dump")).doesNotExist();
        assertThat(backups.resolve("ebee_nightly_20990101_013000.dump")).exists();
        assertThat(backups.resolve("ebee_db_20260101_100000.dump")).exists();
        assertThat(backups.resolve("old.dump")).exists();
        try (var files = Files.list(backups)) {
            assertThat(files.filter(f -> f.getFileName().toString().startsWith("ebee_nightly_"))).hasSize(2);
        }
    }
}
