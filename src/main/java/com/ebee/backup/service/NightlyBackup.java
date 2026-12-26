package com.ebee.backup.service;

import com.ebee.common.config.AppProperties;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Backs the database up every night. A failure reaches the admins through ScheduledJobMonitor. */
@Component
public class NightlyBackup {

    private final BackupService backups;
    private final AppProperties.Backup settings;

    public NightlyBackup(BackupService backups, AppProperties properties) {
        this.backups = backups;
        this.settings = properties.getBackup();
    }

    @Scheduled(cron = "0 30 1 * * *")
    @SchedulerLock(name = "nightlyBackup", lockAtMostFor = "PT1H", lockAtLeastFor = "PT1M")
    public void run() {
        if (settings.isNightly()) {
            backups.nightlyBackup(settings.getKeepDays());
        }
    }
}
