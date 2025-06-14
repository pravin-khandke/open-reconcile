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
        Locale.setDefault(Locale.ENGLISH);
    }

    private List<String> names() throws Exception {
        return files().stream().map(p -> p.getFileName().toString()).toList();
    }

    @Test
    void a_commit_failure_never_had_a_final_file_and_the_temp_file_is_removed() throws Exception {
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
        assertThat(atCommit).hasSize(1).allMatch(n -> n.matches("\\.export-.*\\.tmp"));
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
        // young files are left alone
        export.reconcile(Duration.ofMinutes(5));
        assertThat(Files.exists(orphan)).isTrue();
        export.reconcile(Duration.ZERO);
        assertThat(Files.exists(orphan)).isFalse();
        assertThat(Files.exists(out.resolve(referenced))).isTrue();
        assertThat(Files.exists(foreign)).isTrue();
        assertThat(Files.exists(lookalike)).isTrue();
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
}
