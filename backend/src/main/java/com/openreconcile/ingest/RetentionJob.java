package com.openreconcile.ingest;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes stored files (uploads now, check images later) older than the RETENTION_DAYS setting. Only
 * files go. Payments, invoices, import rows and audit rows are kept. Every {@link ExpiringFileStore}
 * bean takes part, so a new store needs no change here.
 */
@Component
public class RetentionJob {
    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final List<ExpiringFileStore> stores;
    private final SettingsService settings;

    public RetentionJob(List<ExpiringFileStore> stores, SettingsService settings) {
        this.stores = stores;
        this.settings = settings;
    }

    /** Runs daily. The time comes from the property app.retention.cron (default 03:15). */
    @Scheduled(cron = "${app.retention.cron:0 15 3 * * *}")
    void daily() {
        purge(Clock.systemUTC());
    }

    public void purge(Clock clock) {
        Instant cutoff = clock.instant().minus(Duration.ofDays(settings.getInt(SettingKey.RETENTION_DAYS)));
        for (ExpiringFileStore store : stores) {
            try {
                int n = store.purgeOlderThan(cutoff);
                log.info("Retention: {} deleted {} file(s) older than {}", store.getClass().getSimpleName(), n, cutoff);
            } catch (RuntimeException e) {
                log.error("Retention purge failed in {}: {}", store.getClass().getSimpleName(), e.toString());
            }
        }
    }
}
