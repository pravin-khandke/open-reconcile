package com.openreconcile.export;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.ProfileFormat;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;

class ExportServiceTest extends ExportTestBase {

    private static List<String> lines(String csv) {
        return List.of(csv.split("\r\n"));
    }

    @Test
    void split_payment_exports_one_row_per_invoice() throws Exception {
        long p = approved(DAY, "Acme", "600.00", "100.00", "200.00", "300.00");
        OutputProfile prof = csvProfile("PAYMENT_AMOUNT", "Paid", "APPLIED_AMOUNT", "Applied", "INVOICE_NO", "Inv");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.rows()).isEqualTo(3);
        assertThat(r.payments()).isEqualTo(1);
        List<String> l = lines(read(r.file(), "UTF-8"));
        assertThat(l).hasSize(4);
        assertThat(l.get(0)).isEqualTo("Paid,Applied,Inv");
        assertThat(l.subList(1, 4)).containsExactly("600.00,100.00,INV-" + p + "-1", "600.00,200.00,INV-" + p + "-2", "600.00,300.00,INV-" + p + "-3");
    }

    @Test
    void an_overpayment_exports_only_the_allocated_rows() throws Exception {
        approved(DAY, "Over", "150.00", "100.00");
        OutputProfile prof = csvProfile("PAYMENT_AMOUNT", "Paid", "APPLIED_AMOUNT", "Applied");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(lines(read(r.file(), "UTF-8"))).containsExactly("Paid,Applied", "150.00,100.00");
    }

    @Test
    void only_approved_allocations_exported() throws Exception {
        long good = approved(DAY, "Good", "100.00");
        long goodCust = customer("C", "Other");
        allocate(good, invoice(goodCust, "STRAY", "5"), "5.00", "PROPOSED");
        for (String status : new String[] {"NEW", "PROPOSED", "UNMATCHED"}) {
            long p = payment(status, DAY, "Not " + status, "50.00");
            allocate(p, invoice(goodCust, "INV-" + status, "50"), "50.00", status.equals("PROPOSED") ? "PROPOSED" : "CONFIRMED");
        }
        OutputProfile prof = csvProfile("PAYER", "Payer", "INVOICE_NO", "Inv");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.rows()).isEqualTo(1);
        assertThat(lines(read(r.file(), "UTF-8"))).containsExactly("Payer,Inv", "Good,INV-" + good + "-1");
        assertThat(count("SELECT count(*) FROM payment WHERE status IN ('NEW','PROPOSED','UNMATCHED')")).isEqualTo(3);
        assertThat(statusOf(good)).isEqualTo("EXPORTED");
    }

    @Test
    void columns_follow_profile_order_and_labels() throws Exception {
        long p = approved(DAY, "Asha", "75.50");
        OutputProfile prof = csvProfile("CURRENCY", "Cur", "STATUS", "State", "PAYER", "Who", "CUSTOMER_NAME", "Cust", "MATCH_CASE", "Case", "PAYMENT_DATE", "When", "PAYMENT_REF", "Ref");
        ExportResult r = export.export(prof.getId(), "boss");
        String ref = jdbc.queryForObject("SELECT reference FROM payment WHERE id = ?", String.class, p);
        assertThat(lines(read(r.file(), "UTF-8"))).containsExactly("Cur,State,Who,Cust,Case,When,Ref",
                "INR,EXPORTED,Asha,Customer of Asha,,2025-01-15," + ref);
    }

    @Test
    void the_payment_ref_falls_back_to_utr_then_cheque_number_and_the_customer_ref_is_exported() throws Exception {
        long p = approved(DAY, "X", "10.00");
        jdbc.update("UPDATE payment SET reference = ' ', utr = 'UTR9', cheque_no = '123' WHERE id = ?", p);
        long q = approved(DAY, "Y", "10.00");
        jdbc.update("UPDATE payment SET reference = NULL, utr = NULL, cheque_no = '123' WHERE id = ?", q);
        OutputProfile prof = csvProfile("PAYER", "Payer", "PAYMENT_REF", "Ref", "CUSTOMER_REF", "CustRef");
        List<String> l = lines(read(export.export(prof.getId(), "boss").file(), "UTF-8"));
        assertThat(l.get(1)).startsWith("X,UTR9,C-");
        assertThat(l.get(2)).startsWith("Y,123,C-");
    }

    @Test
    void the_match_case_comes_from_the_approved_proposal() throws Exception {
        long p = approved(DAY, "Pc", "10.00");
        long prop = jdbc.queryForObject("INSERT INTO proposal(match_case, difference, confidence, fingerprint) VALUES ('SPLIT', 0, 1, 'f') RETURNING id", Long.class);
        jdbc.update("INSERT INTO proposal_payment(proposal_id, payment_id) VALUES (?, ?)", prop, p);
        OutputProfile prof = csvProfile("MATCH_CASE", "Case");
        assertThat(lines(read(export.export(prof.getId(), "boss").file(), "UTF-8"))).containsExactly("Case", "SPLIT");
    }

    @Test
    void rows_are_ordered_by_payment_date_then_payment_id_then_allocation() throws Exception {
        long late = approved(LocalDate.of(2025, 2, 1), "Late", "1.00");
        long a = approved(LocalDate.of(2025, 1, 1), "A", "1.00");
        long b = approved(LocalDate.of(2025, 1, 1), "B", "1.00");
        OutputProfile prof = csvProfile("PAYER", "Payer");
        assertThat(lines(read(export.export(prof.getId(), "boss").file(), "UTF-8"))).containsExactly("Payer", "A", "B", "Late");
        assertThat(a).isLessThan(b);
        assertThat(late).isLessThan(a);
    }

    @Test
    void delimiter_header_dateformat_encoding_honored() throws Exception {
        approved(DAY, "José", "1234.5000");
        OutputProfile prof = new OutputProfile("euro " + System.nanoTime(), ProfileFormat.CSV, ";", false, "dd/MM/yyyy", "ISO-8859-1",
                cols("PAYMENT_DATE", "Date", "PAYER", "Payer", "APPLIED_AMOUNT", "Amt"));
        prof.setDecimalSeparator(",");
        prof = profiles.create(prof);
        ExportResult r = export.export(prof.getId(), "boss");
        byte[] raw = Files.readAllBytes(r.file());
        assertThat(new String(raw, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("15/01/2025;José;1234,50\r\n");
        assertThat(raw).contains((byte) 0xE9);
    }

    @Test
    void amounts_with_four_decimals_and_inr_values_are_exported_exactly() throws Exception {
        approved(DAY, "A", "10.1234");
        approved(DAY, "B", "99999999999.9999");
        approved(DAY, "C", "5.0000");
        OutputProfile prof = csvProfile("APPLIED_AMOUNT", "A");
        assertThat(lines(read(export.export(prof.getId(), "boss").file(), "UTF-8"))).containsExactly("A", "10.1234", "99999999999.9999", "5.00");
    }

    @Test
    void the_file_name_is_a_slug_with_timestamp_and_batch_id_and_the_extension_of_the_format() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = profiles.create(new OutputProfile("Bank / ERP Ü 2025", ProfileFormat.XLSX, null, true, "yyyy-MM-dd", "UTF-8", cols("PAYER", "P")));
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.file().getFileName().toString()).matches("bank-erp-u-2025_\\d{8}-\\d{6}_" + r.batchId() + "\\.xlsx");
        assertThat(files()).extracting(x -> x.getFileName().toString()).containsExactly(r.fileName());
    }

    @Test
    void export_marks_payments_exported() throws Exception {
        long p1 = approved("A", "1.00");
        long p2 = approved(DAY, "B", "3.00", "1.00", "2.00");
        long v1 = version(p1);
        OutputProfile prof = csvProfile("PAYER", "P");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.rows()).isEqualTo(3);
        assertThat(r.payments()).isEqualTo(2);
        assertThat(statusOf(p1)).isEqualTo("EXPORTED");
        assertThat(statusOf(p2)).isEqualTo("EXPORTED");
        assertThat(version(p1)).isEqualTo(v1 + 1);
        assertThat(jdbc.queryForObject("SELECT exported_by FROM payment WHERE id = ?", String.class, p1)).isEqualTo("boss");
        assertThat(count("SELECT count(*) FROM payment WHERE id = ? AND exported_at IS NOT NULL", p1)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM export_batch_payment WHERE batch_id = ?", r.batchId())).isEqualTo(2);
        var b = jdbc.queryForMap("SELECT * FROM export_batch WHERE id = ?", r.batchId());
        assertThat(b.get("file_name")).isEqualTo(r.file().getFileName().toString());
        assertThat(b.get("row_count")).isEqualTo(3);
        assertThat(b.get("payment_count")).isEqualTo(2);
        assertThat(b.get("created_by")).isEqualTo("boss");
        assertThat(b.get("re_export")).isEqualTo(false);
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'EXPORT' AND entity_id = ?", String.class, String.valueOf(r.batchId()));
        assertThat(detail).contains("\"reExport\":false").contains("\"rows\":3").contains("\"payments\":2");
        assertThat(jdbc.queryForObject("SELECT user_name FROM audit_log WHERE action = 'EXPORT'", String.class)).isEqualTo("boss");
    }

    @Test
    void exported_payments_are_not_picked_again_and_cannot_be_reopened() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        export.export(prof.getId(), "boss");
        ExportResult second = export.export(prof.getId(), "boss");
        assertThat(second.isEmpty()).isTrue();
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
        assertThat(files()).hasSize(1);
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(jdbc.queryForObject("SELECT status FROM allocation WHERE payment_id = ?", String.class, p)).isEqualTo("CONFIRMED");
    }

    @Test
    void no_approved_payments_means_no_file_and_no_batch() throws Exception {
        payment("NEW", DAY, "x", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.isEmpty()).isTrue();
        assertThat(r.file()).isNull();
        assertThat(r.batchId()).isNull();
        assertThat(r.rows()).isZero();
        assertThat(r.message()).contains("no approved payments");
        assertThat(files()).isEmpty();
        assertThat(count("SELECT count(*) FROM export_batch")).isZero();
    }

    @Test
    void an_unknown_profile_is_a_404_and_an_invalid_stored_profile_is_refused() throws Exception {
        approved("A", "1.00");
        assertThatThrownBy(() -> export.export(987654L, "boss")).isInstanceOfSatisfying(ExportException.class, e -> assertThat(e.status()).isEqualTo(404));
        OutputProfile prof = csvProfile("PAYER", "P");
        jdbc.update("UPDATE output_profile SET columns = '[{\"field\":\"BOGUS\",\"label\":\"x\"}]'::jsonb WHERE id = ?", prof.getId());
        assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOfSatisfying(ExportException.class,
                e -> assertThat(e.status()).isEqualTo(400)).hasMessageContaining("BOGUS");
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'APPROVED'")).isEqualTo(1);
        assertThat(files()).isEmpty();
    }

    @Test
    void reexport_is_flagged_in_audit() throws Exception {
        long p = approved(DAY, "A", "3.00", "1.00", "2.00");
        OutputProfile prof = csvProfile("PAYER", "P", "APPLIED_AMOUNT", "A");
        ExportResult first = export.export(prof.getId(), "boss");
        long v = version(p);
        ExportResult again = export.reExport(prof.getId(), first.batchId(), "rev");
        assertThat(again.batchId()).isNotEqualTo(first.batchId());
        assertThat(again.file()).isNotEqualTo(first.file());
        assertThat(read(again.file(), "UTF-8")).isEqualTo(read(first.file(), "UTF-8"));
        assertThat(statusOf(p)).isEqualTo("EXPORTED");
        assertThat(version(p)).isEqualTo(v);
        String detail = jdbc.queryForObject("SELECT detail FROM audit_log WHERE action = 'EXPORT' AND entity_id = ?", String.class, String.valueOf(again.batchId()));
        assertThat(detail).contains("\"reExport\":true").contains("\"originalBatchId\":" + first.batchId());
        var b = jdbc.queryForMap("SELECT * FROM export_batch WHERE id = ?", again.batchId());
        assertThat(b.get("re_export")).isEqualTo(true);
        assertThat(((Number) b.get("source_batch_id")).longValue()).isEqualTo(first.batchId());
        assertThat(count("SELECT count(*) FROM export_batch_payment WHERE batch_id = ?", again.batchId())).isEqualTo(1);
    }

    @Test
    void reexport_of_an_unknown_batch_is_a_404_and_writes_nothing() throws Exception {
        OutputProfile prof = csvProfile("PAYER", "P");
        assertThatThrownBy(() -> export.reExport(prof.getId(), 424242L, "boss")).isInstanceOfSatisfying(ExportException.class,
                e -> assertThat(e.status()).isEqualTo(404));
        assertThat(files()).isEmpty();
    }

    @Test
    void xls_and_csv_contain_same_rows() throws Exception {
        approved(DAY, "Asha", "300.00", "100.00", "200.00");
        approved(LocalDate.of(2025, 1, 20), "Ravi", "10.5000");
        String[] spec = {"PAYMENT_DATE", "Date", "PAYER", "Payer", "INVOICE_NO", "Inv", "APPLIED_AMOUNT", "Amt", "CURRENCY", "Cur"};
        OutputProfile csv = csvProfile(spec);
        OutputProfile xls = profile(ProfileFormat.XLS, "xls", spec);
        OutputProfile xlsx = profile(ProfileFormat.XLSX, "xlsx", spec);
        ExportResult first = export.export(csv.getId(), "boss");
        ExportResult asXls = export.reExport(xls.getId(), first.batchId(), "boss");
        ExportResult asXlsx = export.reExport(xlsx.getId(), first.batchId(), "boss");
        List<List<String>> expected = new ArrayList<>();
        for (String l : lines(read(first.file(), "UTF-8"))) expected.add(List.of(l.split(",")));
        assertThat(expected).hasSize(4);
        for (ExportResult r : List.of(asXls, asXlsx)) {
            try (Workbook wb = WorkbookFactory.create(r.file().toFile())) {
                Sheet s = wb.getSheetAt(0);
                List<List<String>> got = new ArrayList<>();
                for (Row row : s) {
                    List<String> cells = new ArrayList<>();
                    for (Cell c : row) cells.add(text(c));
                    got.add(cells);
                }
                assertThat(got).isEqualTo(expected);
            }
        }
    }

    private static String text(Cell c) {
        return switch (c.getCellType()) {
            case NUMERIC -> org.apache.poi.ss.usermodel.DateUtil.isCellDateFormatted(c)
                    ? c.getLocalDateTimeCellValue().toLocalDate().toString()
                    : Cells.plain(java.math.BigDecimal.valueOf(c.getNumericCellValue()));
            default -> c.getStringCellValue();
        };
    }

    @Test
    void an_unwritable_outbound_folder_fails_and_marks_nothing_exported() throws Exception {
        long p = approved("A", "1.00");
        Path file = Files.createFile(out.resolve("iamafile"));
        setOutbound(file.resolve("sub").toString());
        OutputProfile prof = csvProfile("PAYER", "P");
        assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOfSatisfying(ExportException.class,
                e -> assertThat(e.getMessage()).doesNotContain(out.toString()));
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(count("SELECT count(*) FROM export_batch")).isZero();
    }

    @Test
    void a_missing_outbound_folder_is_created() throws Exception {
        approved("A", "1.00");
        Path sub = out.resolve("a").resolve("b");
        setOutbound(sub.toString());
        ExportResult r = export.export(csvProfile("PAYER", "P").getId(), "boss");
        assertThat(Files.isDirectory(sub)).isTrue();
        assertThat(r.file().getParent().toRealPath()).isEqualTo(sub.toRealPath());
    }

    @Test
    void a_failure_after_the_file_was_written_rolls_back_the_statuses_and_removes_the_file() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        jdbc.execute("CREATE OR REPLACE FUNCTION fail_export() RETURNS trigger AS $$ BEGIN RAISE EXCEPTION 'injected commit failure'; END $$ LANGUAGE plpgsql");
        jdbc.execute("CREATE CONSTRAINT TRIGGER fail_export_at_commit AFTER INSERT ON export_batch DEFERRABLE INITIALLY DEFERRED"
                + " FOR EACH ROW EXECUTE FUNCTION fail_export()");
        try {
            assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOf(ExportException.class)
                    .hasMessageContaining("rolled back");
        } finally {
            jdbc.execute("DROP TRIGGER fail_export_at_commit ON export_batch");
        }
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(count("SELECT count(*) FROM export_batch")).isZero();
        assertThat(count("SELECT count(*) FROM audit_log WHERE action = 'EXPORT'")).isZero();
        assertThat(files()).allMatch(f -> f.getFileName().toString().matches("\\.export-\\d+\\.tmp"));
        // and the next export works
        assertThat(export.export(prof.getId(), "boss").rows()).isEqualTo(1);
    }

    @Test
    void a_character_the_encoding_cannot_represent_fails_the_export_and_leaves_everything_untouched() throws Exception {
        long ok = approved("Plain", "1.00");
        long bad = approved("अशोक", "1.00");
        OutputProfile prof = new OutputProfile("latin " + System.nanoTime(), ProfileFormat.CSV, ",", true, "yyyy-MM-dd", "ISO-8859-1", cols("PAYER", "P"));
        OutputProfile saved = profiles.create(prof);
        assertThatThrownBy(() -> export.export(saved.getId(), "boss")).isInstanceOf(ExportException.class)
                .hasMessageContaining("payment " + bad).hasMessageContaining("ISO-8859-1");
        assertThat(statusOf(ok)).isEqualTo("APPROVED");
        assertThat(statusOf(bad)).isEqualTo("APPROVED");
        assertThat(files()).isEmpty();
        assertThat(count("SELECT count(*) FROM export_batch")).isZero();
    }

    @Test
    void xls_above_the_row_limit_fails_and_marks_nothing() throws Exception {
        long cust = customer("C", "Big");
        long inv = invoice(cust, "I", "1");
        jdbc.update("INSERT INTO payment(source, amount, currency, date, payer, reference, status, return_entry, proposable)"
                + " SELECT 'STATEMENT', 1, 'INR', DATE '2025-01-15', 'P', 'R' || g, 'APPROVED', false, true FROM generate_series(1, 65536) g");
        jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status) SELECT id, ?, 1, 'CONFIRMED' FROM payment", inv);
        OutputProfile xls = profile(ProfileFormat.XLS, "xls", "PAYER", "P");
        assertThatThrownBy(() -> export.export(xls.getId(), "boss")).isInstanceOf(ExportException.class).hasMessageContaining("XLSX");
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'APPROVED'")).isEqualTo(65536);
        assertThat(files()).isEmpty();
    }

    @Test
    void concurrent_exports_export_each_payment_exactly_once() throws Exception {
        for (int i = 0; i < 150; i++) approved(DAY, "P" + i, "1.00", "1.00", "2.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        int threads = 3;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ExportResult>> fs = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Callable<ExportResult> c = () -> {
                go.await();
                return export.export(prof.getId(), "t");
            };
            fs.add(pool.submit(c));
        }
        go.countDown();
        int rows = 0;
        int payments = 0;
        int nonEmpty = 0;
        for (Future<ExportResult> f : fs) {
            ExportResult r = f.get(60, java.util.concurrent.TimeUnit.SECONDS);
            rows += r.rows();
            payments += r.payments();
            if (!r.isEmpty()) nonEmpty++;
        }
        pool.shutdown();
        assertThat(rows).isEqualTo(300);
        assertThat(payments).isEqualTo(150);
        assertThat(nonEmpty).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM export_batch")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM export_batch_payment")).isEqualTo(150);
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'EXPORTED'")).isEqualTo(150);
        assertThat(files()).hasSize(1);
    }

    @Test
    void a_profile_name_with_path_characters_cannot_leave_the_outbound_folder() throws Exception {
        approved("A", "1.00");
        OutputProfile prof = profiles.create(new OutputProfile("../../evil/../x" + System.nanoTime(), ProfileFormat.CSV, ",", true, "yyyy-MM-dd", "UTF-8", cols("PAYER", "P")));
        ExportResult r = export.export(prof.getId(), "boss");
        assertThat(r.file().toRealPath().getParent()).isEqualTo(out.toRealPath());
        assertThat(r.file().getFileName().toString()).matches("[a-z0-9-]+_\\d{8}-\\d{6}_\\d+\\.csv");
        assertThat(files()).hasSize(1);
    }

    @Test
    void an_outbound_setting_with_dot_dot_or_a_relative_path_is_refused() throws Exception {
        long p = approved("A", "1.00");
        OutputProfile prof = csvProfile("PAYER", "P");
        for (String bad : new String[] {out + "/../escape", "relative/dir", "", out + "/x\ny"}) {
            setOutbound(bad);
            assertThatThrownBy(() -> export.export(prof.getId(), "boss")).isInstanceOf(ExportException.class);
        }
        assertThat(statusOf(p)).isEqualTo("APPROVED");
        assertThat(files()).isEmpty();
        assertThat(Files.exists(out.resolveSibling("escape"))).isFalse();
    }

    @Test
    void the_50000_row_xlsx_export_streams_and_completes(@org.junit.jupiter.api.io.TempDir Path stats) throws Exception {
        long cust = customer("C", "Bulk");
        long inv = invoice(cust, "BULK", "1");
        jdbc.update("INSERT INTO payment(source, amount, currency, date, payer, reference, status, return_entry, proposable)"
                + " SELECT 'STATEMENT', 12.3456, 'INR', DATE '2025-01-15' + (g % 30), 'Payer ' || g, 'R' || g, 'APPROVED', false, true FROM generate_series(1, 50000) g");
        jdbc.update("INSERT INTO allocation(payment_id, invoice_id, amount, status) SELECT id, ?, 12.3456, 'CONFIRMED' FROM payment", inv);
        OutputProfile prof = profile(ProfileFormat.XLSX, "bulk", "PAYMENT_DATE", "Date", "PAYER", "Payer", "APPLIED_AMOUNT", "Amt", "CURRENCY", "Cur");
        Runtime rt = Runtime.getRuntime();
        System.gc();
        long before = rt.totalMemory() - rt.freeMemory();
        long t0 = System.nanoTime();
        ExportResult r = export.export(prof.getId(), "boss");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        long usedMb = (rt.totalMemory() - rt.freeMemory() - before) / (1024 * 1024);
        assertThat(r.rows()).isEqualTo(50_000);
        assertThat(count("SELECT count(*) FROM payment WHERE status = 'EXPORTED'")).isEqualTo(50_000);
        assertThat(ms).as("export of 50,000 rows in ms").isLessThan(120_000);
        assertThat(Files.size(r.file())).isGreaterThan(100_000);
        Files.writeString(stats.resolve("export-50k.txt"), "rows=50000 ms=" + ms + " heapDeltaMb=" + usedMb + " bytes=" + Files.size(r.file()) + "\n");
        try (Workbook wb = WorkbookFactory.create(r.file().toFile())) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isEqualTo(50_000);
        }
    }
}
