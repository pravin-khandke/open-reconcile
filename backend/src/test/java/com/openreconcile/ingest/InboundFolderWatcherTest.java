package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class InboundFolderWatcherTest extends IngestTestBase {
    @Autowired InboundFolderWatcher watcher;
    @Autowired InputProfileService profiles;
    @TempDir Path tmp;

    Path inbound;

    @BeforeEach
    void pointAtTempDir() {
        inbound = tmp.resolve("inbound");
        settings.set(SettingKey.INBOUND_PATH, inbound.toString(), "test");
        watcher.setMinAgeMillis(2000);
    }

    @AfterEach
    void stopWatcher() {
        watcher.stop();
    }

    /** Writes a file and ages it so it counts as old enough. */
    private Path drop(Path dir, String name, byte[] content) throws Exception {
        Files.createDirectories(dir);
        Path p = dir.resolve(name);
        Files.write(p, content);
        Files.setLastModifiedTime(p, FileTime.from(Instant.now().minusSeconds(30)));
        return p;
    }

    private int importCount() {
        return jdbc.queryForObject("SELECT count(*) FROM import_file", Integer.class);
    }

    private List<String> names(Path dir) throws Exception {
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    private void twice() {
        watcher.cycle();
        watcher.cycle();
    }

    @Test
    void creates_the_folders_when_missing() {
        watcher.cycle();
        assertThat(inbound.resolve("processed")).isDirectory();
        assertThat(inbound.resolve("failed")).isDirectory();
    }

    @Test
    void watcher_picks_up_file_and_moves_to_processed() throws Exception {
        drop(inbound, "sample.ach", ImportServiceTest.sample("sample.ach"));
        watcher.cycle();   // first sighting: only remembered, not read
        assertThat(importCount()).isZero();
        assertThat(inbound.resolve("sample.ach")).exists();
        watcher.cycle();   // unchanged since the last poll: imported
        assertThat(inbound.resolve("sample.ach")).doesNotExist();
        assertThat(inbound.resolve("processed/sample.ach")).exists();
        assertThat(jdbc.queryForObject("SELECT status FROM import_file", String.class)).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT source FROM import_file", String.class)).isEqualTo("INBOUND");
        assertThat(jdbc.queryForObject("SELECT user_name FROM audit_log WHERE action = 'IMPORT_SUBMITTED'", String.class))
                .isEqualTo("system");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isPositive();
    }

    @Test
    void duplicate_goes_to_processed_with_a_timestamp_prefix_when_the_name_is_taken() throws Exception {
        drop(inbound, "sample.ach", ImportServiceTest.sample("sample.ach"));
        twice();
        drop(inbound, "sample.ach", ImportServiceTest.sample("sample.ach"));
        twice();
        assertThat(jdbc.queryForList("SELECT status FROM import_file ORDER BY id", String.class))
                .containsExactly("DONE", "DUPLICATE");
        List<String> processed = names(inbound.resolve("processed"));
        assertThat(processed).hasSize(2).contains("sample.ach");
        assertThat(processed).anyMatch(n -> n.endsWith("-sample.ach"));
    }

    @Test
    void watcher_moves_bad_file_to_failed() throws Exception {
        drop(inbound, "junk.xyz", "not a bank file".getBytes());
        drop(inbound, "empty.csv", new byte[0]);
        twice();
        assertThat(names(inbound)).doesNotContain("junk.xyz", "empty.csv");
        assertThat(names(inbound.resolve("failed"))).containsExactly("empty.csv", "empty.csv.error.txt", "junk.xyz",
                "junk.xyz.error.txt");
        assertThat(Files.readString(inbound.resolve("failed/junk.xyz.error.txt"))).contains("no plugin supports this file");
        assertThat(Files.readString(inbound.resolve("failed/empty.csv.error.txt"))).contains("empty");
        assertThat(jdbc.queryForObject("SELECT message FROM import_file WHERE original_name = 'junk.xyz'", String.class))
                .isEqualTo("no plugin supports this file");
    }

    @Test
    void ignores_hidden_temp_files_and_symlinks() throws Exception {
        byte[] ach = ImportServiceTest.sample("sample.ach");
        drop(inbound, ".hidden.ach", ach);
        drop(inbound, "~lock.ach", ach);
        drop(inbound, "a.ach.part", ach);
        drop(inbound, "b.ach.TMP", ach);
        drop(inbound, "c.ach.crdownload", ach);
        Path outside = drop(tmp.resolve("elsewhere"), "real.ach", ach);
        Files.createSymbolicLink(inbound.resolve("link.ach"), outside);
        twice();
        assertThat(importCount()).isZero();
        assertThat(names(inbound)).contains(".hidden.ach", "~lock.ach", "a.ach.part", "b.ach.TMP", "c.ach.crdownload",
                "link.ach");
        assertThat(outside).exists();
    }

    @Test
    void does_not_import_a_file_that_is_still_changing_or_too_young() throws Exception {
        Path p = drop(inbound, "grow.ach", ImportServiceTest.sample("sample.ach"));
        watcher.cycle();
        // The copy is still going: the size changes between two polls.
        Files.write(p, ImportServiceTest.sample("sample-returns.ach"), java.nio.file.StandardOpenOption.APPEND);
        Files.setLastModifiedTime(p, FileTime.from(Instant.now().minusSeconds(20)));
        watcher.cycle();
        assertThat(importCount()).isZero();
        assertThat(p).exists();
        watcher.cycle();   // now stable
        assertThat(importCount()).isEqualTo(1);

        watcher.setMinAgeMillis(3_600_000);   // everything is "too young"
        drop(inbound, "young.ach", "x".getBytes());
        twice();
        assertThat(inbound.resolve("young.ach")).exists();
        assertThat(importCount()).isEqualTo(1);
    }

    @Test
    void profile_subfolder_uses_the_profile_and_unknown_folders_are_ignored() throws Exception {
        profiles.create(new InputProfile("In-Bank", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",", true,
                "dd/MM/yyyy", Map.of(CanonicalField.DATE, "Txn Date", CanonicalField.NARRATION, "Narration",
                CanonicalField.UTR, "UTR", CanonicalField.CHEQUE_NO, "Cheque No", CanonicalField.AMOUNT, "Amount",
                CanonicalField.CURRENCY, "Currency")));
        drop(inbound.resolve("in-bank"), "stmt.csv", ImportServiceTest.sample("in-bank-statement.csv"));
        drop(inbound.resolve("nobody"), "stmt.csv", ImportServiceTest.sample("in-bank-statement.csv"));
        drop(inbound, "loose.csv", "a,b\n1,2\n".getBytes());   // no profile: cannot be read
        twice();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isEqualTo(5);
        assertThat(inbound.resolve("in-bank/stmt.csv")).doesNotExist();
        assertThat(inbound.resolve("nobody/stmt.csv")).exists();
        assertThat(names(inbound.resolve("failed"))).contains("loose.csv", "loose.csv.error.txt");
        assertThat(Files.readString(inbound.resolve("failed/loose.csv.error.txt"))).contains("inputProfileId");
    }

    @Test
    void does_not_follow_symlinked_folders_out_of_the_inbound_root() throws Exception {
        profiles.create(new InputProfile("escape", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",", true,
                "dd/MM/yyyy", Map.of(CanonicalField.DATE, "Txn Date", CanonicalField.AMOUNT, "Amount")));
        Path outsideDir = tmp.resolve("outside");
        drop(outsideDir, "stmt.csv", ImportServiceTest.sample("in-bank-statement.csv"));
        drop(outsideDir, "sample.ach", ImportServiceTest.sample("sample.ach"));
        Files.createDirectories(inbound);
        Files.createSymbolicLink(inbound.resolve("escape"), outsideDir);
        // A symlink named like a profile folder, and one named like the processed folder.
        Files.createDirectories(inbound.resolve("processed"));
        twice();
        assertThat(importCount()).isZero();
        assertThat(names(outsideDir)).containsExactly("sample.ach", "stmt.csv");
    }

    @Test
    void one_unreadable_file_does_not_stop_the_cycle() throws Exception {
        Path locked = drop(inbound, "a-locked.ach", ImportServiceTest.sample("sample.ach"));
        Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
        drop(inbound, "b-good.ach", ImportServiceTest.sample("sample-returns.ach"));
        twice();
        assertThat(inbound.resolve("processed/b-good.ach")).exists();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM import_file WHERE status = 'DONE'", Integer.class)).isEqualTo(1);
        assertThat(inbound.resolve("a-locked.ach")).doesNotExist();
        assertThat(inbound.resolve("failed/a-locked.ach.error.txt")).exists();
        // The cycle itself also survives a broken inbound setting.
        Files.writeString(tmp.resolve("not-a-dir"), "x");
        settings.set(SettingKey.INBOUND_PATH, tmp.resolve("not-a-dir").toString(), "test");
        watcher.runAndReschedule();
        assertThat(watcher.lastScheduledDelaySeconds()).isPositive();
    }

    @Test
    void a_file_that_cannot_be_moved_is_not_submitted_again_until_it_changes() throws Exception {
        watcher.cycle();   // creates processed/ and failed/
        Path processed = inbound.resolve("processed");
        Files.setPosixFilePermissions(processed, PosixFilePermissions.fromString("r-xr-xr-x"));
        try {
            Path f = drop(inbound, "stuck.ach", ImportServiceTest.sample("sample.ach"));
            for (int i = 0; i < 5; i++) watcher.cycle();
            assertThat(f).exists();
            assertThat(importCount()).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'IMPORT_SUBMITTED'", Integer.class))
                    .isEqualTo(1);

            Files.setPosixFilePermissions(processed, PosixFilePermissions.fromString("rwxr-xr-x"));
            watcher.cycle();   // unchanged file is still skipped even though the move would now work
            assertThat(importCount()).isEqualTo(1);
            Files.setLastModifiedTime(f, FileTime.from(Instant.now().minusSeconds(60)));   // the file changed
            twice();
            assertThat(importCount()).isEqualTo(2);
            assertThat(f).doesNotExist();
            assertThat(names(processed)).hasSize(1);
        } finally {
            Files.setPosixFilePermissions(processed, PosixFilePermissions.fromString("rwxr-xr-x"));
        }
    }

    @Test
    void picks_up_a_changed_poll_interval_on_every_cycle() {
        settings.set(SettingKey.INBOUND_POLL_SECONDS, "7", "test");
        watcher.runAndReschedule();
        assertThat(watcher.lastScheduledDelaySeconds()).isEqualTo(7);
        settings.set(SettingKey.INBOUND_POLL_SECONDS, "11", "test");
        watcher.runAndReschedule();
        assertThat(watcher.lastScheduledDelaySeconds()).isEqualTo(11);
    }
}
