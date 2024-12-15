package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.admin.SettingKey;
import com.openreconcile.domain.ImportFile;
import com.openreconcile.domain.ImportFileRepository;
import com.openreconcile.plugin.api.CustomerRecord;
import com.openreconcile.plugin.api.Direction;
import com.openreconcile.plugin.api.InvoiceRecord;
import com.openreconcile.plugin.api.ParseResult;
import com.openreconcile.plugin.api.PaymentRecord;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
class ImportPersisterTest extends IngestTestBase {
    @Autowired ImportPersister persister;
    @Autowired ImportFileRepository files;
    @Autowired TransactionTemplate tx;

    private static final LocalDate D = LocalDate.of(2024, 10, 5);

    private long newFile() {
        String sha = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        return files.save(new ImportFile("t.csv", sha, "tabular", ImportFile.RUNNING)).getId();
    }

    private ImportPersister.Outcome run(ParseResult r) {
        long id = newFile();
        return tx.execute(s -> persister.persist(id, r, "INR"));
    }

    private static PaymentRecord credit(String amount, String utr, String cheque, String ref, String narration) {
        return new PaymentRecord(new BigDecimal(amount), "INR", D, ref, utr, cheque, narration, "P",
                Direction.CREDIT, false, null, "STATEMENT");
    }

    private static ParseResult pays(PaymentRecord... p) {
        return ParseResult.ofPayments(List.of(p));
    }

    private int paymentCount() {
        return jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class);
    }

    @Test
    void same_utr_in_two_files_creates_one_payment() {
        var first = run(pays(credit("100.00", "UTR1", null, null, "a")));
        var second = run(pays(credit("100.00", "UTR1", null, null, "a")));
        assertThat(first.imported()).isEqualTo(1);
        assertThat(second.imported()).isZero();
        assertThat(second.skipped()).isEqualTo(1);
        assertThat(paymentCount()).isEqualTo(1);
    }

    @Test
    void same_utr_twice_in_one_file_creates_one_payment() {
        var out = run(pays(credit("5", "U9", null, null, null), credit("5", "U9", null, null, null)));
        assertThat(out.imported()).isEqualTo(1);
        assertThat(out.skipped()).isEqualTo(1);
    }

    @Test
    void two_same_day_payments_with_no_keys_both_import() {
        var out = run(pays(credit("25.00", null, null, null, "WIRE FEE"), credit("25.00", " ", "", "  ", "WIRE FEE")));
        assertThat(out.imported()).isEqualTo(2);
        assertThat(paymentCount()).isEqualTo(2);
        // Importing the same statement again double counts such rows: the known limitation.
        run(pays(credit("25.00", null, null, null, "WIRE FEE")));
        assertThat(paymentCount()).isEqualTo(3);
    }

    @Test
    void same_cheque_amount_and_date_is_skipped_but_other_amount_is_not() {
        run(pays(credit("1000.00", null, "000123", null, null)));
        var out = run(pays(credit("1000.0000", null, "000123", null, null), credit("999.00", null, "000123", null, null)));
        assertThat(out.imported()).isEqualTo(1);
        assertThat(out.skipped()).isEqualTo(1);
        assertThat(paymentCount()).isEqualTo(2);
    }

    @Test
    void ach_same_trace_amount_and_date_is_skipped() {
        PaymentRecord ach = new PaymentRecord(new BigDecimal("1250.00"), "USD", D, "031000050000001", null, null, "x",
                "n", Direction.CREDIT, false, "PAYROLL", "ACH");
        run(pays(ach));
        var out = run(pays(ach));
        assertThat(out.skipped()).isEqualTo(1);
        assertThat(paymentCount()).isEqualTo(1);
    }

    @Test
    void returns_reversals_and_debits_are_unmatched_never_new() {
        PaymentRecord ret = new PaymentRecord(new BigDecimal("1.00"), "USD", D, "t1", null, null, null, null,
                Direction.CREDIT, true, "RETURN", "ACH");
        PaymentRecord revUpper = new PaymentRecord(new BigDecimal("2.00"), "USD", D, "t2", null, null, null, null,
                Direction.CREDIT, false, " REVERSAL ", "ACH");
        PaymentRecord revLower = new PaymentRecord(new BigDecimal("3.00"), "USD", D, "t3", null, null, null, null,
                Direction.CREDIT, false, "reversal", "ACH");
        PaymentRecord debit = new PaymentRecord(new BigDecimal("4.00"), "USD", D, "t4", null, null, null, null,
                Direction.DEBIT, false, "PAYROLL", "ACH");
        PaymentRecord normal = new PaymentRecord(new BigDecimal("5.00"), "USD", D, "t5", null, null, null, null,
                Direction.UNKNOWN, false, "PAYROLL", "ACH");
        run(pays(ret, revUpper, revLower, debit, normal));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT amount::int AS a, status, return_entry FROM payment ORDER BY amount");
        assertThat(rows).extracting(r -> r.get("status")).containsExactly("UNMATCHED", "UNMATCHED", "UNMATCHED", "UNMATCHED", "NEW");
        assertThat(rows).extracting(r -> r.get("return_entry")).containsExactly(true, true, true, false, false);
    }

    @Test
    void negative_amount_with_unknown_direction_is_a_debit_stored_as_unmatched() {
        PaymentRecord neg = new PaymentRecord(new BigDecimal("-25.50"), "INR", D, null, "N1", null, "fee", null,
                Direction.UNKNOWN, false, null, "STATEMENT");
        run(pays(neg));
        Map<String, Object> row = jdbc.queryForMap("SELECT amount, status, return_entry FROM payment");
        assertThat((BigDecimal) row.get("amount")).isEqualByComparingTo("25.50");
        assertThat(row.get("status")).isEqualTo("UNMATCHED");
        assertThat(row.get("return_entry")).isEqualTo(false);
        // A negative amount with a known direction is still invalid, and zero is accepted as it is (proposable).
        PaymentRecord bad = new PaymentRecord(new BigDecimal("-1"), "INR", D, null, "N2", null, null, null,
                Direction.CREDIT, false, null, "STATEMENT");
        assertThatThrownBy(() -> run(pays(bad))).isInstanceOf(ImportValidationException.class).hasMessageContaining("negative");
        PaymentRecord zero = new PaymentRecord(BigDecimal.ZERO, "INR", D, null, "N3", null, null, null,
                Direction.CREDIT, false, null, "STATEMENT");
        run(pays(zero));
        assertThat(jdbc.queryForObject("SELECT status FROM payment WHERE utr = 'N3'", String.class)).isEqualTo("NEW");
    }

    private static PaymentRecord ret(String amount, String utr, String cheque, String ref) {
        return new PaymentRecord(new BigDecimal(amount), "INR", D, ref, utr, cheque, "return", null,
                Direction.CREDIT, true, "RETURN", "STATEMENT");
    }

    private int countWhere(String where) {
        return jdbc.queryForObject("SELECT count(*) FROM payment WHERE " + where, Integer.class);
    }

    @Test
    void credit_and_return_sharing_a_utr_in_one_file_are_both_stored() {
        var out = run(pays(credit("100", "SAME", null, null, "a"), ret("100", "SAME", null, null)));
        assertThat(out.imported()).isEqualTo(2);
        assertThat(countWhere("status = 'NEW' AND return_entry = false AND utr = 'SAME'")).isEqualTo(1);
        assertThat(countWhere("status = 'UNMATCHED' AND return_entry = true AND utr = 'SAME'")).isEqualTo(1);
    }

    @Test
    void credit_file_then_return_file_and_the_reverse_order_both_store_both() {
        run(pays(credit("100", "U-A", null, null, "a")));
        assertThat(run(pays(ret("100", "U-A", null, null))).imported()).isEqualTo(1);
        run(pays(ret("200", "U-B", null, null)));
        assertThat(run(pays(credit("200", "U-B", null, null, "b"))).imported()).isEqualTo(1);
        assertThat(countWhere("utr IN ('U-A','U-B')")).isEqualTo(4);
        assertThat(countWhere("utr IN ('U-A','U-B') AND status = 'NEW'")).isEqualTo(2);
    }

    @Test
    void cheque_and_ach_return_with_the_same_keys_as_the_credit_are_stored() {
        var out = run(pays(credit("500", null, "000777", null, null), ret("500", null, "000777", null)));
        assertThat(out.imported()).isEqualTo(2);
        PaymentRecord ach = new PaymentRecord(new BigDecimal("9"), "USD", D, "TRACE1", null, null, null, null,
                Direction.CREDIT, false, "PAYROLL", "ACH");
        PaymentRecord achReturn = new PaymentRecord(new BigDecimal("9"), "USD", D, "TRACE1", null, null, null, null,
                Direction.CREDIT, true, "RETURN", "ACH");
        assertThat(run(pays(ach)).imported()).isEqualTo(1);
        assertThat(run(pays(achReturn)).imported()).isEqualTo(1);
    }

    @Test
    void the_same_return_or_the_same_credit_twice_is_still_deduped_and_debits_count_as_non_proposable() {
        assertThat(run(pays(ret("5", "R1", null, null), ret("5", "R1", null, null))).skipped()).isEqualTo(1);
        assertThat(run(pays(ret("5", "R1", null, null))).skipped()).isEqualTo(1);
        run(pays(credit("7", "C1", null, null, null)));
        assertThat(run(pays(credit("7", "C1", null, null, null))).skipped()).isEqualTo(1);
        PaymentRecord debit = new PaymentRecord(new BigDecimal("3"), "INR", D, null, "D1", null, null, null,
                Direction.DEBIT, false, null, "STATEMENT");
        run(pays(debit));
        assertThat(run(pays(debit)).skipped()).isEqualTo(1);
        // A debit and a return are both non-proposable, so they share the same scope.
        assertThat(run(pays(ret("3", "D1", null, null))).skipped()).isEqualTo(1);
        assertThat(countWhere("proposable = false")).isEqualTo(2);
        assertThat(countWhere("proposable = true")).isEqualTo(1);
    }

    @Test
    void amount_with_five_decimals_fails_the_whole_file_and_names_the_record() {
        long id = newFile();
        ParseResult r = pays(credit("1.00", "OK1", null, null, null), credit("1.00001", "BAD", null, null, null));
        assertThatThrownBy(() -> tx.execute(s -> persister.persist(id, r, "INR")))
                .isInstanceOf(ImportValidationException.class).hasMessageContaining("payment record 2")
                .hasMessageContaining("decimal");
        assertThat(paymentCount()).isZero();
    }

    @Test
    void trailing_zeros_beyond_four_decimals_are_fine() {
        assertThat(run(pays(credit("1.500000", "Z1", null, null, null))).imported()).isEqualTo(1);
    }

    @Test
    void currency_not_enabled_fails_the_file() {
        PaymentRecord eur = new PaymentRecord(new BigDecimal("1"), "EUR", D, null, "E1", null, null, null,
                Direction.CREDIT, false, null, "STATEMENT");
        long id = newFile();
        assertThatThrownBy(() -> tx.execute(s -> persister.persist(id, pays(credit("1", "E0", null, null, null), eur), "INR")))
                .isInstanceOf(ImportValidationException.class).hasMessageContaining("EUR").hasMessageContaining("payment record 2");
        assertThat(paymentCount()).isZero();
    }

    @Test
    void missing_currency_falls_back_to_the_default() {
        PaymentRecord p = new PaymentRecord(new BigDecimal("1"), null, D, null, "C1", null, null, null,
                Direction.CREDIT, false, null, "STATEMENT");
        run(pays(p));
        assertThat(jdbc.queryForObject("SELECT currency FROM payment", String.class)).isEqualTo("INR");
    }

    @Test
    void blank_record_is_skipped_with_a_warning_and_does_not_crash() {
        PaymentRecord blank = new PaymentRecord(null, null, null, null, null, null, null, null, null, false, null, null);
        var out = run(pays(blank, credit("7", "B1", null, null, null)));
        assertThat(out.imported()).isEqualTo(1);
        assertThat(out.skipped()).isEqualTo(1);
        assertThat(out.warnings()).anyMatch(w -> w.contains("payment record 1") && w.contains("blank"));
    }

    @Test
    void source_type_maps_to_payment_source() {
        PaymentRecord chk = new PaymentRecord(new BigDecimal("9"), "INR", D, null, null, "77", null, null,
                Direction.CREDIT, false, null, "CHECK");
        run(pays(chk));
        assertThat(jdbc.queryForObject("SELECT source FROM payment", String.class)).isEqualTo("CHECK_OCR");
        PaymentRecord odd = new PaymentRecord(new BigDecimal("9"), "INR", D, null, "O1", null, null, null,
                Direction.CREDIT, false, null, "CARRIER_PIGEON");
        assertThatThrownBy(() -> run(pays(odd))).isInstanceOf(ImportValidationException.class);
    }

    @Test
    void invoices_import_with_remaining_equal_to_amount_and_existing_numbers_are_skipped() {
        InvoiceRecord a = new InvoiceRecord("INV-1", "C1", new BigDecimal("100.50"), "INR", D, D.plusDays(30));
        var first = run(new ParseResult(null, List.of(a), List.of(new CustomerRecord("C1", "Acme")), null));
        assertThat(first.imported()).isEqualTo(2);
        InvoiceRecord changed = new InvoiceRecord("INV-1", "C1", new BigDecimal("999"), "INR", D, D.plusDays(30));
        InvoiceRecord fresh = new InvoiceRecord("INV-2", "C1", new BigDecimal("10"), "INR", D, null);
        var second = run(new ParseResult(null, List.of(changed, fresh), null, null));
        assertThat(second.imported()).isEqualTo(1);
        assertThat(second.skipped()).isEqualTo(1);
        assertThat(second.warnings()).anyMatch(w -> w.contains("INV-1") && w.contains("already exists"));
        assertThat(jdbc.queryForObject("SELECT amount FROM invoice WHERE number='INV-1'", BigDecimal.class))
                .isEqualByComparingTo("100.50");
        assertThat(jdbc.queryForObject("SELECT remaining FROM invoice WHERE number='INV-1'", BigDecimal.class))
                .isEqualByComparingTo("100.50");
        assertThat(jdbc.queryForObject("SELECT due_date FROM invoice WHERE number='INV-2'", LocalDate.class))
                .isEqualTo(D);
    }

    @Test
    void unknown_customer_ref_auto_creates_the_customer_with_a_warning() {
        InvoiceRecord a = new InvoiceRecord("INV-9", "NEW-CUST", new BigDecimal("5"), "INR", D, D);
        InvoiceRecord b = new InvoiceRecord("INV-10", "NEW-CUST", new BigDecimal("6"), "INR", D, D);
        var out = run(new ParseResult(null, List.of(a, b), null, null));
        assertThat(out.imported()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT name FROM customer WHERE external_ref='NEW-CUST'", String.class))
                .isEqualTo("NEW-CUST");
        assertThat(out.warnings()).filteredOn(w -> w.contains("NEW-CUST")).hasSize(1);
    }

    @Test
    void customers_are_upserted_by_external_ref() {
        run(new ParseResult(null, null, List.of(new CustomerRecord("C7", "Old Name")), null));
        run(new ParseResult(null, null, List.of(new CustomerRecord("C7", "New Name")), null));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM customer", String.class)).isEqualTo("New Name");
    }

    @Test
    void fifty_thousand_invoices_import_in_chunks() {
        List<InvoiceRecord> inv = new ArrayList<>();
        for (int i = 0; i < 50_000; i++) {
            inv.add(new InvoiceRecord("BIG-" + i, "BC" + (i % 500), new BigDecimal("10.00"), "INR", D, D.plusDays(30)));
        }
        long start = System.nanoTime();
        var out = run(new ParseResult(null, inv, null, null));
        assertThat(out.imported()).isEqualTo(50_000);
        assertThat((System.nanoTime() - start) / 1_000_000_000L).isLessThan(120);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice", Integer.class)).isEqualTo(50_000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM customer", Integer.class)).isEqualTo(500);
    }

    @Test
    void five_thousand_payments_import() {
        List<PaymentRecord> p = new ArrayList<>();
        for (int i = 0; i < 5_000; i++) p.add(credit("1.00", "BULK-" + i, null, null, null));
        assertThat(run(ParseResult.ofPayments(p)).imported()).isEqualTo(5_000);
    }

    private static PaymentRecord ocrCheck(String amount, Direction dir, Map<String, String> attrs) {
        return new PaymentRecord(new BigDecimal(amount), "USD", D, null, null, "5521", "memo", "Acme", dir, false,
                null, "CHECK", attrs);
    }

    @Test
    void ocr_attributes_are_stored_and_a_read_check_is_new() {
        run(pays(ocrCheck("1250.00", Direction.CREDIT, Map.of("ocr.page", "2", "ocr.confidence.amount", "0.91",
                "ocr.confidence.payer", "0.40", "ocr.low.payer", "true", "ocr.micr", "x"))));
        var row = jdbc.queryForMap("SELECT source, status, proposable, needs_manual_entry, source_page, "
                + "ocr_confidence->'confidence'->>'amount' AS amt, ocr_confidence->'low'->>0 AS low FROM payment");
        assertThat(row.get("source")).isEqualTo("CHECK_OCR");
        assertThat(row.get("status")).isEqualTo("NEW");
        assertThat(row.get("proposable")).isEqualTo(true);
        assertThat(row.get("needs_manual_entry")).isEqualTo(false);
        assertThat(row.get("source_page")).isEqualTo(2);
        assertThat(row.get("amt")).isEqualTo("0.91");
        assertThat(row.get("low")).isEqualTo("payer");
    }

    @Test
    void manual_entry_record_is_unmatched_not_proposable_and_never_deduplicated() {
        Map<String, String> a = Map.of("ocr.page", "1", "ocr.manual_entry", "true", "ocr.low.amount", "true");
        var out = run(pays(ocrCheck("0.00", Direction.UNKNOWN, a), ocrCheck("0.00", Direction.UNKNOWN, a)));
        assertThat(out.imported()).isEqualTo(2);
        var row = jdbc.queryForMap("SELECT status, proposable, needs_manual_entry FROM payment LIMIT 1");
        assertThat(row.get("status")).isEqualTo("UNMATCHED");
        assertThat(row.get("proposable")).isEqualTo(false);
        assertThat(row.get("needs_manual_entry")).isEqualTo(true);
    }

    @Test
    void non_ocr_rows_have_no_ocr_fields() {
        run(pays(credit("5", "U1", null, null, null)));
        var row = jdbc.queryForMap("SELECT ocr_confidence, source_page, needs_manual_entry FROM payment");
        assertThat(row.get("ocr_confidence")).isNull();
        assertThat(row.get("source_page")).isNull();
        assertThat(row.get("needs_manual_entry")).isEqualTo(false);
    }

    @Test
    void manual_entry_attribute_is_ignored_for_other_sources() {
        PaymentRecord r = new PaymentRecord(new BigDecimal("12.00"), "USD", D, null, "UTRX", null, null, "P", Direction.CREDIT,
                false, null, "STATEMENT", Map.of("ocr.manual_entry", "true"));
        run(pays(r));
        var row = jdbc.queryForMap("SELECT status, proposable, needs_manual_entry FROM payment");
        assertThat(row.get("status")).isEqualTo("NEW");
        assertThat(row.get("proposable")).isEqualTo(true);
        assertThat(row.get("needs_manual_entry")).isEqualTo(false);
    }
}
