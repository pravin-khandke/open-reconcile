package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class RetentionJobTest extends IngestTestBase {
    @Autowired ImportService service;
    @Autowired RetentionJob retention;
    @Autowired ImportFileRepository files;

    private ImportFile importAch(String name, byte[] bytes) throws Exception {
        return service.submitTracked(name, bytes, Optional.empty(), Optional.of("USD"), ImportSource.UPLOAD, "a")
                .done().get(60, TimeUnit.SECONDS);
    }

    @Test
    void retention_job_deletes_old_files_but_keeps_payments() throws Exception {
        ImportFile old = importAch("old.ach", ImportServiceTest.sample("sample.ach"));
        ImportFile recent = importAch("recent.ach", ImportServiceTest.sample("sample-returns.ach"));
        Path oldPath = Path.of(files.findById(old.getId()).orElseThrow().getStoredPath());
        Path recentPath = Path.of(files.findById(recent.getId()).orElseThrow().getStoredPath());
        assertThat(oldPath).exists();
        settings.set(SettingKey.RETENTION_DAYS, "30", "test");
        jdbc.update("UPDATE import_file SET created_at = now() - interval '40 days' WHERE id = ?", old.getId());
        int payments = jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class);
        int audits = jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class);

        retention.purge(Clock.systemUTC());

        assertThat(oldPath).doesNotExist();
        assertThat(recentPath).exists();
        ImportFile after = files.findById(old.getId()).orElseThrow();
        assertThat(after.getStoredPath()).isNull();
        assertThat(after.getStatus()).isEqualTo("DONE");
        assertThat(files.findById(recent.getId()).orElseThrow().getStoredPath()).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isEqualTo(payments);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log", Integer.class)).isGreaterThanOrEqualTo(audits);
        assertThat(Files.exists(recentPath)).isTrue();
    }

    @Test
    void every_registered_store_is_asked_and_one_failure_does_not_stop_the_others() {
        List<Instant> seen = new ArrayList<>();
        ExpiringFileStore broken = cutoff -> {
            throw new IllegalStateException("disk gone");
        };
        ExpiringFileStore ok = cutoff -> {
            seen.add(cutoff);
            return 0;
        };
        Clock clock = Clock.fixed(Instant.parse("2024-12-01T00:00:00Z"), ZoneOffset.UTC);
        new RetentionJob(List.of(broken, ok), settings).purge(clock);
        assertThat(seen).containsExactly(Instant.parse("2024-12-01T00:00:00Z").minus(Duration.ofDays(365)));
    }
}
