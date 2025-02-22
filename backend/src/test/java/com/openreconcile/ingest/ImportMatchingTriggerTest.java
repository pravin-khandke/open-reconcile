package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.domain.ImportFile;
import com.openreconcile.matching.MatchRunSummary;
import com.openreconcile.matching.MatchRunner;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The matching run starts after an import has committed, in the background, and only for a successful import. */
@SpringBootTest
@Import(ImportMatchingTriggerTest.Recorder.class)
class ImportMatchingTriggerTest extends IngestTestBase {
    record Call(long importFileId, boolean inTransaction, int paymentsVisible, String thread) {}

    static final BlockingQueue<Call> CALLS = new LinkedBlockingQueue<>();

    @TestConfiguration
    static class Recorder {
        @Bean
        @Primary
        MatchRunner recordingRunner(org.springframework.jdbc.core.JdbcTemplate jdbc) {
            return id -> {
                int visible = jdbc.queryForObject("SELECT count(*) FROM payment WHERE import_file_id = ?", Integer.class, id);
                CALLS.add(new Call(id, TransactionSynchronizationManager.isActualTransactionActive(), visible,
                        Thread.currentThread().getName()));
                return new MatchRunSummary(0, 0, 0, 0, 0, 0, false, false);
            };
        }
    }

    @Autowired ImportService service;
    @Autowired InputProfileService profiles;

    @BeforeEach
    void clear() {
        CALLS.clear();
    }

    private InputProfile profile(String name) {
        return profiles.create(new InputProfile(name, ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",", true,
                "yyyy-MM-dd", Map.of(CanonicalField.DATE, "D", CanonicalField.AMOUNT, "A", CanonicalField.UTR, "U",
                CanonicalField.CURRENCY, "C")));
    }

    private ImportFile submit(String file, String csv, InputProfile p) throws Exception {
        return service.submitTracked(file, csv.getBytes(StandardCharsets.UTF_8), Optional.of(p.getId()), Optional.empty(),
                ImportSource.UPLOAD, "alice").done().get(60, TimeUnit.SECONDS);
    }

    @Test
    void a_successful_import_starts_the_matching_run_after_commit_and_off_the_import_thread() throws Exception {
        ImportFile f = submit("ok.csv", "D,A,U,C\n2024-10-01,10.00,T1,INR\n2024-10-02,20.00,T2,INR\n", profile("trig-ok"));
        assertThat(f.getStatus()).isEqualTo("DONE");
        Call call = CALLS.poll(30, TimeUnit.SECONDS);
        assertThat(call).isNotNull();
        assertThat(call.importFileId()).isEqualTo(f.getId());
        assertThat(call.paymentsVisible()).as("payments are committed before the run starts").isEqualTo(2);
        assertThat(call.inTransaction()).isFalse();
        assertThat(call.thread()).isEqualTo("matching-job");
        assertThat(CALLS.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void a_failed_import_does_not_start_a_matching_run() throws Exception {
        ImportFile f = submit("bad.csv", "D,A,U,C\n2024-10-01,oops,T1,INR\n", profile("trig-bad"));
        assertThat(f.getStatus()).isEqualTo("FAILED");
        assertThat(CALLS.poll(1, TimeUnit.SECONDS)).isNull();
    }

    @Test
    void a_duplicate_file_does_not_start_a_matching_run() throws Exception {
        InputProfile p = profile("trig-dup");
        String csv = "D,A,U,C\n2024-10-01,10.00,D1,INR\n";
        submit("one.csv", csv, p);
        assertThat(CALLS.poll(30, TimeUnit.SECONDS)).isNotNull();
        ImportFile dup = submit("two.csv", csv, p);
        assertThat(dup.getStatus()).isEqualTo("DUPLICATE");
        assertThat(CALLS.poll(1, TimeUnit.SECONDS)).isNull();
        assertThat(dup.getDuplicateOf()).as("the duplicate points at the import that holds the bytes").isNotNull();
    }
}
