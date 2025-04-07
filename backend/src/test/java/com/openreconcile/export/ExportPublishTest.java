package com.openreconcile.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsValidationException;
import com.openreconcile.profile.OutputProfile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;

/** The file appears under its final name only after the database commit. */
class ExportPublishTest extends ExportTestBase {

    @AfterEach
    void clearHooks() {
        export.setBeforeCommitHook(null);
        export.setBeforePublishHook(null);
        export.setAfterCommitHook(null);
        Locale.setDefault(Locale.ENGLISH);
    }

    private List<String> names() throws Exception {
        return files().stream().map(p -> p.getFileName().toString()).toList();
    }

    @Test
    void a_commit_failure_never_had_a_final_file_and_the_temp_file_is_swept() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        List<String> atCommit = new ArrayList<>();
        export.setBeforeCommitHook(dir -> {
            try {
                atCommit.addAll(names());
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        jdbc.execute("CREATE OR REPLACE FUNCTION fail_export() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'injected commit failure'; END $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE CONSTRAINT TRIGGER fail_export_at_commit AFTER INSERT ON export_batch DEFERRABLE INITIALLY DEFERRED"
                + " FOR EACH ROW EXECUTE FUNCTION fail_export()");
        try {
            assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOf(ExportException.class).hasMessageContaining("rolled back");
        } finally {
            jdbc.execute("DROP TRIGGER fail_export_at_commit ON export_batch");
        }
        assertThat(atCommit).hasSize(1).allMatch(n -> n.matches("\\.export-\\d+\\.tmp"));
        // a commit phase error keeps the temp file for the age based sweep: never a final file
        assertThat(names()).allMatch(n -> n.matches("\\.export-\\d+\\.tmp"));
        export.reconcile(Duration.ZERO);
        assertThat(names()).isEmpty();
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(count("SELECT count(*) FROM export_batch")).isZero();
    }

    private long failPublish(long paymentId, OutputProfile prof) throws Exception {
        export.setBeforePublishHook(target -> {
            try {
                Files.createDirectories(target.resolve("blocker"));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOfSatisfying(ExportException.class, e -> {
            assertThat(e.status()).isEqualTo(500);
            assertThat(e.code()).isEqualTo("PUBLISH_FAILED");
            assertThat(e.getMessage()).contains("re-export").doesNotContain(out.toString());
        });
        export.setBeforePublishHook(null);
        return jdbc.queryForObject("SELECT id FROM export_batch", Long.class);
    }

    @Test
    void a_failed_rename_after_the_commit_keeps_the_export_and_the_reconciler_publishes_it() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isFalse();
        String tmp = jdbc.queryForObject("SELECT temp_file_name FROM export_batch WHERE id = ?", String.class, batch);
        String finalName = jdbc.queryForObject("SELECT file_name FROM export_batch WHERE id = ?", String.class, batch);
        assertThat(Files.exists(out.resolve(tmp))).isTrue();
        // the blocker is still there: the reconciler cannot publish and must keep the referenced temp file
        assertThat(export.reconcile(Duration.ZERO)).isZero();
        assertThat(Files.exists(out.resolve(tmp))).isTrue();
        deleteTree(out.resolve(finalName));
        assertThat(export.reconcile(Duration.ZERO)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isTrue();
        assertThat(jdbc.queryForObject("SELECT temp_file_name FROM export_batch WHERE id = ?", String.class, batch)).isNull();
        assertThat(names()).containsExactly(finalName);
        assertThat(read(out.resolve(finalName), "UTF-8")).isEqualTo("P\r\nA\r\n");
        // the payment is not exported twice
        assertThat(export.export(prof.getId(), "boss").isEmpty()).isTrue();
    }

    @Test
    void a_crash_between_the_link_and_the_temp_delete_is_repaired_by_the_reconciler() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        String tmp = jdbc.queryForObject("SELECT temp_file_name FROM export_batch WHERE id = ?", String.class, batch);
        String finalName = jdbc.queryForObject("SELECT file_name FROM export_batch WHERE id = ?", String.class, batch);
        deleteTree(out.resolve(finalName));
        Files.createLink(out.resolve(finalName), out.resolve(tmp));
        assertThat(names()).containsExactlyInAnyOrder(tmp, finalName);
        assertThat(export.reconcile(Duration.ZERO)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isTrue();
        assertThat(names()).containsExactly(finalName);
        assertThat(read(out.resolve(finalName), "UTF-8")).isEqualTo("P\r\nA\r\n");
    }

    @Test
    void a_different_file_at_the_final_name_is_still_refused_and_both_files_stay() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        String tmp = jdbc.queryForObject("SELECT temp_file_name FROM export_batch WHERE id = ?", String.class, batch);
        String finalName = jdbc.queryForObject("SELECT file_name FROM export_batch WHERE id = ?", String.class, batch);
        deleteTree(out.resolve(finalName));
        Files.writeString(out.resolve(finalName), "someone else's file");
        assertThat(export.reconcile(Duration.ZERO)).isZero();
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isFalse();
        assertThat(names()).containsExactlyInAnyOrder(tmp, finalName);
        assertThat(read(out.resolve(finalName), "UTF-8")).isEqualTo("someone else's file");
    }

    private static void deleteTree(Path p) throws Exception {
        try (var s = Files.walk(p)) {
            for (Path x : s.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(x);
        }
    }

    @Test
    void the_reconciler_deletes_old_orphan_temp_files_but_not_referenced_young_or_foreign_ones() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        String referenced = jdbc.queryForObject("SELECT temp_file_name FROM export_batch WHERE id = ?", String.class, batch);
        Path orphan = Files.writeString(out.resolve(".export-777.tmp"), "x");
        Path foreign = Files.writeString(out.resolve("keep-me.txt"), "x");
        Path lookalike = Files.writeString(out.resolve(".export-abc.txt"), "x");
        Path letters = Files.writeString(out.resolve(".export-foo.tmp"), "x");
        // young files are left alone
        export.reconcile(Duration.ofMinutes(5));
        assertThat(Files.exists(orphan)).isTrue();
        export.reconcile(Duration.ZERO);
        assertThat(Files.exists(orphan)).isFalse();
        assertThat(Files.exists(out.resolve(referenced))).isTrue();
        assertThat(Files.exists(foreign)).isTrue();
        assertThat(Files.exists(lookalike)).isTrue();
        assertThat(Files.exists(letters)).isTrue();
    }

    @Test
    void published_files_get_the_configured_mode_and_the_default_is_0640() throws Exception {
        Assumptions.assumeTrue(Files.getFileStore(out).supportsFileAttributeView("posix"));
        approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        Path f = export.export(prof.getId(), "boss").file();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(f))).isEqualTo("rw-r-----");
        settings.set(SettingKey.OUTBOUND_FILE_MODE, "0600", "test");
        approved("B", "1.00");
        Path g = export.export(prof.getId(), "boss").file();
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(g))).isEqualTo("rw-------");
        settings.set(SettingKey.OUTBOUND_FILE_MODE, "0640", "test");
    }

    @Test
    void the_file_mode_setting_must_be_octal() {
        for (String bad : new String[] {"999", "rw-r--r--", "", "07777", "64"}) {
            assertThatThrownBy(() -> settings.set(SettingKey.OUTBOUND_FILE_MODE, bad, "test")).isInstanceOf(SettingsValidationException.class);
        }
        settings.set(SettingKey.OUTBOUND_FILE_MODE, "644", "test");
        settings.set(SettingKey.OUTBOUND_FILE_MODE, "0640", "test");
    }

    @Test
    void month_names_do_not_depend_on_the_default_locale() throws Exception {
        approved("A", "1.00");
        Locale.setDefault(Locale.FRENCH);
        OutputProfile prof = csvProfile("PAYMENT_DATE", "D");
        prof.setDateFormat("dd-MMM-yyyy");
        profiles.update(prof);
        assertThat(read(export.export(prof.getId(), "boss").file(), "UTF-8")).isEqualTo("D\r\n15-Jan-2025\r\n");
    }

    private String column(long batch, String col) {
        return jdbc.queryForObject("SELECT " + col + " FROM export_batch WHERE id = ?", String.class, batch);
    }

    @Test
    void re_exporting_an_unpublished_batch_publishes_that_batch_and_creates_no_new_one() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        ExportResult r = export.reExport(null, batch, "rev");
        assertThat(r.batchId()).isEqualTo(batch);
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
        assertThat(export.reconcile(Duration.ZERO)).isZero();
        assertThat(names()).containsExactly(column(batch, "file_name"));
        assertThat(read(out.resolve(column(batch, "file_name")), "UTF-8")).isEqualTo("P\r\nA\r\n");
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isTrue();
        assertThat(column(batch, "temp_file_name")).isNull();
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'EXPORT' AND entity_id = ? AND detail LIKE '%\"reExport\":true%'", String.valueOf(batch))).isEqualTo(1);
        // once published it is a normal batch: a further re-export is a new batch and a new file
        assertThat(export.reExport(null, batch, "rev").batchId()).isNotEqualTo(batch);
    }

    @Test
    void re_exporting_an_unpublished_batch_with_both_files_gone_regenerates_it_in_the_same_batch_when_forced() throws Exception {
        long p = approved(DAY, "A", "3.00", "1.00", "2.00");
        OutputProfile prof = csvProfile("PAYER", "P", "APPLIED_AMOUNT", "A");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        Files.delete(out.resolve(column(batch, "temp_file_name")));
        ExportResult r = export.reExport(null, batch, true, "rev");
        assertThat(r.batchId()).isEqualTo(batch);
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
        assertThat(names()).containsExactly(column(batch, "file_name"));
        assertThat(read(out.resolve(column(batch, "file_name")), "UTF-8")).isEqualTo("P,A\r\nA,1.00\r\nA,2.00\r\n");
        assertThat(export.reconcile(Duration.ZERO)).isZero();
        assertThat(names()).hasSize(1);
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
    }

    @Test
    void a_final_file_is_never_overwritten() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        Path target = out.resolve(column(batch, "file_name"));
        deleteTree(target);
        Files.writeString(target, "somebody else's file");
        assertThatThrownBy(() -> export.reExport(null, batch, "rev")).isInstanceOfSatisfying(ExportException.class,
                e -> assertThat(e.code()).isEqualTo("PUBLISH_FAILED"));
        assertThat(Files.readString(target)).isEqualTo("somebody else's file");
        assertThat(Files.exists(out.resolve(column(batch, "temp_file_name")))).isTrue();
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isFalse();
    }

    @Test
    void a_crash_after_the_rename_before_the_flag_only_marks_the_batch_published() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        ExportResult r = export.export(prof.getId(), "boss");
        long modified = Files.getLastModifiedTime(r.file()).toMillis();
        jdbc.update("UPDATE export_batch SET published = FALSE, temp_file_name = '.export-424242.tmp' WHERE id = ?", r.batchId());
        assertThat(export.reconcile(Duration.ZERO)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, r.batchId())).isTrue();
        assertThat(names()).containsExactly(r.fileName());
        assertThat(Files.getLastModifiedTime(r.file()).toMillis()).isEqualTo(modified);
    }

    @Test
    void a_commit_error_seen_by_the_client_after_a_successful_commit_still_publishes_the_batch() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        export.setAfterCommitHook(() -> { throw new IllegalStateException("connection reset while reading the commit answer"); });
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(r.batchId()).isNotNull();
        assertThat(names()).containsExactly(r.fileName());
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, r.batchId())).isTrue();
    }

    private void breakFlagUpdate() {
        jdbc.execute("CREATE OR REPLACE FUNCTION fail_publish_flag() RETURNS trigger AS $$ BEGIN IF NEW.published AND NOT OLD.published THEN"
                + " RAISE EXCEPTION 'injected flag failure'; END IF; RETURN NEW; END $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER fail_publish_flag BEFORE UPDATE ON export_batch FOR EACH ROW EXECUTE FUNCTION fail_publish_flag()");
    }

    private void fixFlagUpdate() {
        jdbc.execute("DROP TRIGGER IF EXISTS fail_publish_flag ON export_batch");
    }

    @Test
    void a_failed_flag_update_after_the_move_says_the_file_is_there_and_not_to_re_export() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        breakFlagUpdate();
        try {
            assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOfSatisfying(ExportException.class, e -> {
                assertThat(e.status()).isEqualTo(500);
                assertThat(e.code()).isEqualTo("PUBLISHED_FLAG_PENDING");
                assertThat(e.getMessage()).contains("IS in the outbound folder").contains("Do not re-export").doesNotContain("put in the outbound folder");
            });
        } finally {
            fixFlagUpdate();
        }
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(names()).hasSize(1).allMatch(n -> n.endsWith(".csv"));
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch", Boolean.class)).isFalse();
        assertThat(export.reconcile(Duration.ZERO)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch", Boolean.class)).isTrue();
        assertThat(names()).hasSize(1);
    }

    @Test
    void regeneration_without_force_is_refused_with_409_and_writes_nothing() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        Files.delete(out.resolve(column(batch, "temp_file_name")));
        assertThatThrownBy(() -> export.reExport(null, batch, "rev")).isInstanceOfSatisfying(ExportException.class, e -> {
            assertThat(e.status()).isEqualTo(409);
            assertThat(e.getMessage()).contains("may already have been delivered");
        });
        assertThat(names()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isFalse();
    }

    @Test
    void regeneration_is_refused_for_another_file_format_or_another_profile() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        OutputProfile other = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        Files.delete(out.resolve(column(batch, "temp_file_name")));
        assertThatThrownBy(() -> export.reExport(other.getId(), batch, true, "rev")).isInstanceOfSatisfying(ExportException.class,
                e -> assertThat(e.status()).isEqualTo(409));
        jdbc.update("UPDATE output_profile SET format = 'XLSX' WHERE id = ?", prof.getId());
        assertThatThrownBy(() -> export.reExport(null, batch, true, "rev")).isInstanceOfSatisfying(ExportException.class, e -> {
            assertThat(e.status()).isEqualTo(409);
            assertThat(e.getMessage()).contains("format");
        });
        assertThat(names()).isEmpty();
    }

    @Test
    void two_concurrent_recoveries_leave_one_file_and_no_temp() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        Files.delete(out.resolve(column(batch, "temp_file_name")));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var go = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<ExportResult>> fs = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            fs.add(pool.submit(() -> {
                go.await();
                return export.reExport(null, batch, true, "rev");
            }));
        }
        go.countDown();
        for (var f : fs) assertThat(f.get(60, java.util.concurrent.TimeUnit.SECONDS).batchId()).isEqualTo(batch);
        pool.shutdown();
        assertThat(names()).containsExactly(column(batch, "file_name"));
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isTrue();
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
    }

    @Test
    void an_audit_failure_does_not_turn_a_published_recovery_into_an_error() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        jdbc.execute("CREATE OR REPLACE FUNCTION fail_audit() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'injected audit failure'; END $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE TRIGGER fail_audit BEFORE INSERT ON audit_log FOR EACH ROW WHEN (NEW.action = 'EXPORT') EXECUTE FUNCTION fail_audit()");
        try {
            assertThat(export.reExport(null, batch, "rev").batchId()).isEqualTo(batch);
        } finally {
            jdbc.execute("DROP TRIGGER fail_audit ON audit_log");
        }
        assertThat(jdbc.queryForObject("SELECT published FROM export_batch WHERE id = ?", Boolean.class, batch)).isTrue();
        assertThat(names()).containsExactly(column(batch, "file_name"));
    }

    @Test
    void the_recovery_audit_detail_has_row_and_payment_counts() throws Exception {
        long p = approved(DAY, "A", "3.00", "1.00", "2.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        long batch = failPublish(p, prof);
        deleteTree(out.resolve(column(batch, "file_name")));
        export.reExport(null, batch, "rev");
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'EXPORT' AND entity_id = ? AND detail LIKE '%recovered%'", String.class, String.valueOf(batch));
        assertThat(detail).contains("\"rows\":2").contains("\"payments\":1");
    }
}
