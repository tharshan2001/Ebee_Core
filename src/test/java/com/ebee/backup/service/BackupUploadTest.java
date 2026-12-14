package com.ebee.backup.service;

import com.ebee.common.config.AppProperties;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BackupUploadTest {

    @TempDir Path root;

    private BackupService service(Path backups) {
        AppProperties properties = mock(AppProperties.class, RETURNS_DEEP_STUBS);
        when(properties.getBackup().getDir()).thenReturn(backups.toString());
        return new BackupService(mock(BackupAuditRecorder.class), properties, new DataSourceProperties());
    }

    private static MockMultipartFile upload(String name) {
        return new MockMultipartFile("file", name, "application/octet-stream", "not a dump".getBytes());
    }

    @Test
    void aFilenameCannotLeaveTheBackupFolder() {
        Path backups = root.resolve("backups");

        assertThatThrownBy(() -> service(backups).uploadBackup(upload("../escaped.dump")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(root.resolve("escaped.dump")).doesNotExist();
    }

    @Test
    void aFileThatIsNotADumpIsNotKept() {
        Path backups = root.resolve("backups");

        assertThatThrownBy(() -> service(backups).uploadBackup(upload("broken.dump")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Files.exists(backups.resolve("broken.dump"))).isFalse();
    }
}
