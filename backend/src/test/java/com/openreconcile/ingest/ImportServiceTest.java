package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.InputProfileService;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
class ImportServiceTest extends IngestTestBase {
    @Autowired ImportService service;
    @Autowired JobRunner runner;
    @Autowired UploadStore store;
    @Autowired ImportFileRepository files;
    @Autowired InputProfileService profiles;

    static byte[] sample(String name) throws Exception {
        return Files.readAllBytes(Path.of("..", "sample-data", name));
    }

    static byte[] bytes(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    ImportFile finish(ImportService.Submission s) throws Exception {
        return s.done().get(60, TimeUnit.SECONDS);
    }

    ImportFile ach(String name, byte[] content) throws Exception {
        return finish(service.submitTracked(name, content, Optional.empty(), Optional.of("USD"), ImportSource.UPLOAD, "alice"));
    }

    InputProfile inProfile(String name) {
        return profiles.create(new InputProfile(name, ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",", true,
                "dd/MM/yyyy", Map.of(CanonicalField.DATE, "Txn Date", CanonicalField.NARRATION, "Narration",
                CanonicalField.UTR, "UTR", CanonicalField.CHEQUE_NO, "Cheque No", CanonicalField.AMOUNT, "Amount",
                CanonicalField.CURRENCY, "Currency")));
    }

    InputProfile simpleProfile(String name, String dateFormat) {
        return profiles.create(new InputProfile(name, ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",", true,
                dateFormat, Map.of(CanonicalField.DATE, "D", CanonicalField.AMOUNT, "A", CanonicalField.UTR, "U",
                CanonicalField.CURRENCY, "C")));
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    @Test
    void ach_file_imports_as_new_payments_and_records_the_job() throws Exception {
        ImportFile f = ach("sample.ach", sample("sample.ach"));
        assertThat(f.getStatus()).isEqualTo("DONE");
        assertThat(f.getKind()).isEqualTo("nacha");
        assertThat(f.getRowsImported()).isPositive();
        assertThat(f.getFinishedAt()).isNotNull();
        assertThat(jdbc.queryForList("SELECT DISTINCT status FROM payment", String.class)).contains("NEW");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE import_file_id = ?", Integer.class, f.getId()))
                .isEqualTo(f.getRowsImported());
        assertThat(jdbc.queryForList("SELECT action FROM audit_log WHERE entity = 'import_file' AND entity_id = ?",
                String.class, String.valueOf(f.getId()))).contains("IMPORT_SUBMITTED");
        assertThat(jdbc.queryForObject("SELECT user_name FROM audit_log WHERE action = 'IMPORT_SUBMITTED' AND entity_id = ?",
                String.class, String.valueOf(f.getId()))).isEqualTo("alice");
    }

    @Test
    void ach_return_entry_not_proposable() throws Exception {
        ImportFile f = ach("sample-returns.ach", sample("sample-returns.ach"));
        assertThat(f.getStatus()).isEqualTo("DONE");
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT status, return_entry FROM payment");
        assertThat(rows).isNotEmpty();
        assertThat(rows).allSatisfy(r -> {
            assertThat(r.get("status")).isEqualTo("UNMATCHED");
            assertThat(r.get("return_entry")).isEqualTo(true);
        });
    }

    @Test
    void same_file_twice_second_is_duplicate() throws Exception {
        ImportFile first = ach("sample.ach", sample("sample.ach"));
        int payments = count("payment");
        ImportService.Submission again = service.submitTracked("copy-of-sample.ach", sample("sample.ach"),
                Optional.empty(), Optional.of("USD"), ImportSource.UPLOAD, "bob");
        ImportFile second = finish(again);
        assertThat(second.getStatus()).isEqualTo("DUPLICATE");
        assertThat(second.getDuplicateOf()).isEqualTo(first.getId());
        assertThat(second.getId()).isNotEqualTo(first.getId());
        assertThat(count("payment")).isEqualTo(payments);
    }

    @Test
    void no_plugin_supports_file_fails_with_the_exact_message() throws Exception {
        ImportFile f = ach("mystery.bin", bytes("hello world"));
        assertThat(f.getStatus()).isEqualTo("FAILED");
        assertThat(f.getMessage()).isEqualTo("no plugin supports this file");
    }

    @Test
    void failed_file_can_be_resubmitted_and_then_succeeds() throws Exception {
        InputProfile p = inProfile("in-bank");
        byte[] csv = sample("in-bank-statement.csv");
        // No input profile, so the tabular plugin cannot read it.
        ImportFile failed = finish(service.submitTracked("stmt.csv", csv, Optional.empty(), Optional.empty(),
                ImportSource.UPLOAD, "alice"));
        assertThat(failed.getStatus()).isEqualTo("FAILED");
        assertThat(failed.getMessage()).contains("tabular").contains("inputProfileId");
        assertThat(count("payment")).isZero();

        ImportFile ok = finish(service.submitTracked("stmt.csv", csv, Optional.of(p.getId()), Optional.empty(),
                ImportSource.UPLOAD, "alice"));
        assertThat(ok.getStatus()).isEqualTo("DONE");
        assertThat(ok.getRowsImported()).isEqualTo(5);
        assertThat(ok.getInputProfileId()).isEqualTo(p.getId());
        assertThat(count("payment")).isEqualTo(5);
    }

    @Test
    void bad_row_fails_the_whole_file_names_row_and_plugin_and_saves_nothing() throws Exception {
        InputProfile p = simpleProfile("badrow", "yyyy-MM-dd");
        ImportFile f = finish(service.submitTracked("bad.csv", bytes("D,A,U,C\n2024-10-01,1.00,U1,INR\n2024-10-02,oops,U2,INR\n"),
                Optional.of(p.getId()), Optional.empty(), ImportSource.UPLOAD, "alice"));
        assertThat(f.getStatus()).isEqualTo("FAILED");
        assertThat(f.getMessage()).contains("tabular").contains("3");
        assertThat(count("payment")).isZero();
    }

    @Test
    void five_decimals_and_disabled_currency_fail_the_file() throws Exception {
        InputProfile p = simpleProfile("strict", "yyyy-MM-dd");
        ImportFile dec = finish(service.submitTracked("dec.csv", bytes("D,A,U,C\n2024-10-01,1.00001,U1,INR\n"),
                Optional.of(p.getId()), Optional.empty(), ImportSource.UPLOAD, "a"));
        assertThat(dec.getStatus()).isEqualTo("FAILED");
        assertThat(dec.getMessage()).contains("decimal").contains("payment record 1");
        ImportFile cur = finish(service.submitTracked("cur.csv", bytes("D,A,U,C\n2024-10-01,1.00,U1,EUR\n"),
                Optional.of(p.getId()), Optional.empty(), ImportSource.UPLOAD, "a"));
        assertThat(cur.getStatus()).isEqualTo("FAILED");
        assertThat(cur.getMessage()).contains("EUR");
        assertThat(count("payment")).isZero();
    }

    @Test
    void same_utr_in_two_different_files_creates_one_payment() throws Exception {
        InputProfile p = simpleProfile("utrs", "yyyy-MM-dd");
        finish(service.submitTracked("a.csv", bytes("D,A,U,C\n2024-10-01,10.00,SHARED-1,INR\n"), Optional.of(p.getId()),
                Optional.empty(), ImportSource.UPLOAD, "a"));
        ImportFile second = finish(service.submitTracked("b.csv",
                bytes("D,A,U,C\n2024-10-01,10.00,SHARED-1,INR\n2024-10-02,20.00,OTHER-2,INR\n"), Optional.of(p.getId()),
                Optional.empty(), ImportSource.UPLOAD, "a"));
        assertThat(second.getStatus()).isEqualTo("DONE");
        assertThat(second.getRowsImported()).isEqualTo(1);
        assertThat(second.getRowsSkipped()).isEqualTo(1);
        assertThat(second.getMessage()).contains("skipped");
        assertThat(count("payment")).isEqualTo(2);
    }

    @Test
    void us_statement_debits_and_refunds_are_unmatched() throws Exception {
        InputProfile p = profiles.create(new InputProfile("us-bank", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, ",",
                true, "MM/dd/yyyy", Map.of(CanonicalField.DATE, "Posting Date", CanonicalField.NARRATION, "Description",
                CanonicalField.CHEQUE_NO, "Check Number", CanonicalField.AMOUNT, "Amount", CanonicalField.CURRENCY, "Currency")));
        ImportFile f = finish(service.submitTracked("us.csv", sample("us-bank-statement.csv"), Optional.of(p.getId()),
                Optional.empty(), ImportSource.UPLOAD, "a"));
        assertThat(f.getStatus()).isEqualTo("DONE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status = 'UNMATCHED'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE status = 'NEW'", Integer.class)).isEqualTo(3);
    }

    @Test
    void invoices_and_customers_import_through_profiles() throws Exception {
        InputProfile inv = profiles.create(new InputProfile("inv", ProfileKind.INVOICES, ProfileFormat.CSV, ",", true,
                "yyyy-MM-dd", Map.of(CanonicalField.INVOICE_NO, "No", CanonicalField.CUSTOMER_REF, "Cust",
                CanonicalField.AMOUNT, "Amt", CanonicalField.DATE, "Issued", CanonicalField.DUE_DATE, "Due")));
        ImportFile f = finish(service.submitTracked("inv.csv",
                bytes("No,Cust,Amt,Issued,Due\nINV-1,C1,100.00,2024-10-01,2024-10-31\nINV-2,C2,5,2024-10-02,\n"),
                Optional.of(inv.getId()), Optional.empty(), ImportSource.UPLOAD, "a"));
        assertThat(f.getStatus()).isEqualTo("DONE");
        assertThat(count("invoice")).isEqualTo(2);
        assertThat(count("customer")).isEqualTo(2);
        assertThat(f.getMessage()).contains("customer C1");
    }

    @Test
    void restart_recovery_fails_running_rows_and_requeues_queued_rows() throws Exception {
        byte[] content = sample("sample.ach");
        String sha = "r".repeat(64);
        ImportFile running = new ImportFile("running.ach", sha, "nacha", ImportFile.RUNNING);
        running = files.save(running);
        ImportFile queued = new ImportFile("queued.ach", "q".repeat(64), "UNKNOWN", ImportFile.QUEUED);
        queued.setCurrency("USD");
        queued = files.save(queued);
        queued.setStoredPath(store.save(queued.getId(), queued.getSha256(), content).toString());
        files.save(queued);

        runner.recover();

        ImportFile r = files.findById(running.getId()).orElseThrow();
        assertThat(r.getStatus()).isEqualTo("FAILED");
        assertThat(r.getMessage()).isEqualTo("interrupted by restart");
        long queuedId = queued.getId();
        awaitStatus(queuedId, "DONE");
        assertThat(count("payment")).isPositive();
    }

    @Test
    void user_supplied_name_is_sanitised_and_never_used_as_a_path() throws Exception {
        ImportFile f = service.submit("../../evil\u0000/../..//etc/passwd.ach", sample("sample.ach"), Optional.empty(),
                ImportSource.UPLOAD);
        assertThat(f.getOriginalName()).isEqualTo("passwd.ach");
        awaitStatus(f.getId(), "DONE", "FAILED");
        ImportFile saved = files.findById(f.getId()).orElseThrow();
        assertThat(saved.getStoredPath()).endsWith(f.getId() + "-" + f.getSha256().substring(0, 16) + ".bin")
                .doesNotContain("passwd").doesNotContain("evil");
        assertThat(Files.exists(Path.of(saved.getStoredPath()))).isTrue();
    }

    @Test
    void empty_content_is_rejected_and_bad_profile_is_rejected() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.submit("x.csv", new byte[0], Optional.empty(), ImportSource.UPLOAD))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> service.submit("x.csv", bytes("a"), Optional.of(999_999L), ImportSource.UPLOAD))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("input profile");
    }

    private void awaitStatus(long id, String... statuses) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (System.nanoTime() < deadline) {
            String s = files.findById(id).orElseThrow().getStatus();
            if (List.of(statuses).contains(s)) return;
            Thread.sleep(25);
        }
        throw new AssertionError("import " + id + " did not reach " + List.of(statuses));
    }
}
