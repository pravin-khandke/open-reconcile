package com.openreconcile.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class NachaParserTest {
    private static final Path SAMPLES = Path.of("..", "sample-data");

    // ---------- helpers that build structurally valid files with computed controls ----------

    private static String pad(String s, int n) { return String.format("%-" + n + "s", s); }
    private static String num(long v, int n) { return String.format("%0" + n + "d", v); }

    static String fileHeader(String created) {
        return "101 021000018 123456780" + created + "0930A094101" + pad("FICTIONAL TEST BANK", 23)
                + pad("EXAMPLE PAY CO", 23) + pad("", 8);
    }

    static String batchHeader(String eff, int batchNo) {
        return "5200" + pad("EXAMPLE PAY CO", 16) + pad("", 20) + "1999999999" + "PPD" + pad("VENDOR PAY", 10)
                + "      " + eff + "   1" + "12345678" + num(batchNo, 7);
    }

    static String entry(String code, String dfi, long cents, String id, String name, boolean addenda, String trace) {
        return "6" + code + dfi + "0" + pad("000111222333", 17) + num(cents, 10) + pad(id, 15) + pad(name, 22)
                + "  " + (addenda ? "1" : "0") + trace;
    }

    static String entry(String code, String dfi, long cents) {
        return entry(code, dfi, cents, "INV-1", "ACME SUPPLIES LLC", false, "123456780000001");
    }

    static String addenda05(String text) {
        return "705" + pad(text, 80) + "0001" + "0000001";
    }

    static String addendaCode(String type, String reason) {
        return "7" + type + reason + "123456780000001" + "      " + "03100005" + pad("INFO", 44) + "123456780000009";
    }

    private static boolean isCredit(String code) {
        return List.of("21", "22", "23", "24", "31", "32", "33", "34").contains(code);
    }

    /** Wraps batches (each a header-less list of entry/addenda lines) with headers, controls and file control. */
    static List<String> assemble(String created, String eff, List<List<String>> batches, boolean padTo10) {
        List<String> out = new ArrayList<>();
        out.add(fileHeader(created));
        long fHash = 0, fDebit = 0, fCredit = 0, fCount = 0;
        int bn = 0;
        for (List<String> body : batches) {
            bn++;
            out.add(batchHeader(eff, bn));
            long hash = 0, debit = 0, credit = 0, count = 0;
            for (String l : body) {
                out.add(l);
                count++;
                if (l.charAt(0) == '6') {
                    hash += Long.parseLong(l.substring(3, 11));
                    long cents = Long.parseLong(l.substring(29, 39));
                    if (isCredit(l.substring(1, 3))) credit += cents; else debit += cents;
                }
            }
            out.add("8200" + num(count, 6) + num(hash % 10_000_000_000L, 10) + num(debit, 12) + num(credit, 12)
                    + "1999999999" + pad("", 19) + pad("", 6) + "12345678" + num(bn, 7));
            fHash += hash; fDebit += debit; fCredit += credit; fCount += count;
        }
        long blocks = (out.size() + 1 + 9) / 10;
        out.add("9" + num(batches.size(), 6) + num(blocks, 6) + num(fCount, 8) + num(fHash % 10_000_000_000L, 10)
                + num(fDebit, 12) + num(fCredit, 12) + pad("", 39));
        if (padTo10) while (out.size() % 10 != 0) out.add("9".repeat(94));
        return out;
    }

    /** Batch 1: credit 1250.00 with a 05 addenda, then debit 320.75. Lines: 0 hdr,1 bh,2 e1,3 a,4 e2,5 bc,6 fc. */
    static List<String> valid() {
        return assemble("241114", "241115", List.of(List.of(
                entry("22", "03100005", 125000, "INV-2024-0042", "ACME SUPPLIES LLC", true, "123456780000001"),
                addenda05("Invoice 0042 payment"),
                entry("27", "02100002", 32075, "UTIL-NOV", "EXAMPLE POWER CO", false, "123456780000002"))), false);
    }

    private static InputStream stream(List<String> lines, String eol) {
        return new ByteArrayInputStream((String.join(eol, lines) + eol).getBytes(StandardCharsets.US_ASCII));
    }

    private static List<NachaEntry> parse(List<String> lines) { return NachaParser.parse(stream(lines, "\n")); }

    private static List<String> tamper(List<String> lines, int index, int from, int to, String value) {
        List<String> copy = new ArrayList<>(lines);
        String l = copy.get(index);
        copy.set(index, l.substring(0, from) + value + l.substring(to));
        return copy;
    }

    private static InputStream file(String name) throws IOException {
        return Files.newInputStream(SAMPLES.resolve(name));
    }

    // ---------- the five brief tests ----------

    @Test
    void parses_94_char_records() throws IOException {
        List<NachaEntry> entries = NachaParser.parse(file("sample.ach"));
        assertThat(entries).hasSize(3);
        NachaEntry first = entries.get(0);
        assertThat(first.transactionCode()).isEqualTo("22");
        assertThat(first.individualName()).isEqualTo("ACME SUPPLIES LLC");
        assertThat(first.individualId()).isEqualTo("INV-2024-0042");
        assertThat(first.traceNumber()).isEqualTo("123456780000001");
        assertThat(first.effectiveDate()).isEqualTo(LocalDate.of(2024, 11, 15));
        assertThat(first.companyName()).isEqualTo("EXAMPLE PAY CO");
        assertThat(first.companyEntryDescription()).isEqualTo("VENDOR PAY");
        assertThat(first.isReturn()).isFalse();
        assertThat(first.returnReasonCode()).isNull();
        assertThat(first.addendaInfo()).isNull();
        assertThat(entries.get(1).amount()).isEqualTo(new BigDecimal("500.00"));
        assertThat(entries.get(2).isDebit()).isTrue();
        assertThat(entries.get(2).amount()).isEqualTo(new BigDecimal("320.75"));
    }

    @Test
    void amount_in_cents_becomes_decimal() throws IOException {
        NachaEntry e = NachaParser.parse(file("sample.ach")).get(0);
        assertThat(e.amount()).isEqualTo(new BigDecimal("1250.00"));
        assertThat(e.amount().scale()).isEqualTo(2);
    }

    @Test
    void return_entry_flagged() throws IOException {
        List<NachaEntry> entries = NachaParser.parse(file("sample-returns.ach"));
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).isReturn()).isTrue();
        assertThat(entries.get(0).returnReasonCode()).isEqualTo("R01");
    }

    @Test
    void bad_record_length_gives_error_with_line_number() {
        List<String> lines = valid();
        lines.set(2, lines.get(2).substring(0, 90));
        assertThatThrownBy(() -> parse(lines))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 3")
                .hasMessageContaining("94")
                .satisfies(t -> assertThat(((ImportParseException) t).getRow()).isEqualTo(3));
    }

    @Test
    void batch_and_file_control_totals_verified() {
        assertThat(parse(valid())).hasSize(2);
        // batch control total credit wrong (control says 1.00, entries sum to 1250.00)
        assertThatThrownBy(() -> parse(tamper(valid(), 5, 32, 44, num(100, 12))))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 6")
                .hasMessageContaining("Batch 1 control")
                .hasMessageContaining("total credit")
                .hasMessageContaining("expected 1250.00")
                .hasMessageContaining("actual 1.00");
        assertThatThrownBy(() -> parse(tamper(valid(), 5, 20, 32, num(1, 12))))
                .hasMessageContaining("Batch 1 control").hasMessageContaining("total debit")
                .hasMessageContaining("expected 320.75").hasMessageContaining("actual 0.01");
        assertThatThrownBy(() -> parse(tamper(valid(), 5, 4, 10, num(2, 6))))
                .hasMessageContaining("Batch 1 control").hasMessageContaining("entry/addenda count")
                .hasMessageContaining("expected 3").hasMessageContaining("actual 2");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 31, 43, num(1, 12))))
                .hasMessageContaining("Row 7").hasMessageContaining("File control").hasMessageContaining("total debit");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 43, 55, num(1, 12))))
                .hasMessageContaining("File control").hasMessageContaining("total credit");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 13, 21, num(9, 8))))
                .hasMessageContaining("File control").hasMessageContaining("entry/addenda count");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 1, 7, num(2, 6))))
                .hasMessageContaining("File control").hasMessageContaining("batch count");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 7, 13, num(3, 6))))
                .hasMessageContaining("File control").hasMessageContaining("block count")
                .hasMessageContaining("expected 1").hasMessageContaining("actual 3");
    }

    // ---------- further tests ----------

    @Test
    void entry_hash_mismatch_reported_for_batch_and_file() {
        assertThatThrownBy(() -> parse(tamper(valid(), 5, 10, 20, num(5, 10))))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Batch 1 control").hasMessageContaining("entry hash")
                .hasMessageContaining("expected 0005200007") // 03100005 + 02100002
                .hasMessageContaining("actual 0000000005");
        assertThatThrownBy(() -> parse(tamper(valid(), 6, 21, 31, num(5, 10))))
                .hasMessageContaining("File control").hasMessageContaining("entry hash")
                .hasMessageContaining("expected 0005200007").hasMessageContaining("actual 0000000005");
    }

    @Test
    void entry_hash_keeps_rightmost_ten_digits() {
        List<String> body = new ArrayList<>();
        for (int i = 0; i < 200; i++) body.add(entry("22", "99999999", 100));
        List<NachaEntry> entries = parse(assemble("241114", "241115", List.of(body), true));
        assertThat(entries).hasSize(200);  // 200 x 99999999 = 19999999800, control holds 9999999800
    }

    @Test
    void crlf_line_endings_accepted() {
        assertThat(NachaParser.parse(stream(valid(), "\r\n"))).hasSize(2);
    }

    @Test
    void padding_lines_of_nines_and_trailing_blank_line_allowed() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(
                entry("22", "03100005", 125000), entry("27", "02100002", 100))), true);
        assertThat(lines).hasSize(10);
        assertThat(lines.get(9)).isEqualTo("9".repeat(94));
        assertThat(parse(lines)).hasSize(2);
        List<String> withBlank = new ArrayList<>(lines);
        withBlank.add("");
        assertThat(parse(withBlank)).hasSize(2); // stream() adds a final newline, so two trailing blanks
    }

    @Test
    void non_padding_content_after_file_control_rejected() {
        List<String> lines = valid();
        lines.add(entry("22", "03100005", 100));
        assertThatThrownBy(() -> parse(lines)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 8").hasMessageContaining("after file control");
    }

    @Test
    void notification_of_change_addenda_is_not_a_return() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(
                entry("21", "03100005", 0, "INV-1", "ACME SUPPLIES LLC", true, "123456780000001"),
                addendaCode("98", "C01"))), false);
        List<NachaEntry> entries = parse(lines);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).isReturn()).isFalse();
        assertThat(entries.get(0).returnReasonCode()).isNull();
        assertThat(entries.get(0).addendaInfo()).isNull();
    }

    @Test
    void addenda_without_indicator_rejected() {
        List<String> bad = assemble("241114", "241115", List.of(List.of(
                entry("22", "03100005", 100), addenda05("orphan"))), false);
        assertThatThrownBy(() -> parse(bad)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 4").hasMessageContaining("addenda indicator");
    }

    @Test
    void addenda_directly_after_batch_header_rejected() {
        List<String> bad = assemble("241114", "241115", List.of(List.of(
                addenda05("orphan"), entry("22", "03100005", 100))), false);
        assertThatThrownBy(() -> parse(bad)).hasMessageContaining("Row 3").hasMessageContaining("addenda");
    }

    @Test
    void entry_outside_batch_rejected() {
        List<String> lines = new ArrayList<>(valid());
        lines.add(1, entry("22", "03100005", 100)); // between file header and batch header
        assertThatThrownBy(() -> parse(lines)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 2").hasMessageContaining("outside a batch");
    }

    @Test
    void century_rule_uses_file_creation_date() {
        List<String> y2024 = assemble("241114", "241115", List.of(List.of(entry("22", "03100005", 100))), false);
        assertThat(parse(y2024).get(0).effectiveDate()).isEqualTo(LocalDate.of(2024, 11, 15));
        List<String> y2000 = assemble("991231", "000102", List.of(List.of(entry("22", "03100005", 100))), false);
        assertThat(parse(y2000).get(0).effectiveDate()).isEqualTo(LocalDate.of(2000, 1, 2));
        List<String> back = assemble("000102", "991231", List.of(List.of(entry("22", "03100005", 100))), false);
        assertThat(parse(back).get(0).effectiveDate()).isEqualTo(LocalDate.of(1999, 12, 31));
    }

    @Test
    void invalid_effective_date_rejected_with_line_number() {
        List<String> lines = assemble("241114", "241345", List.of(List.of(entry("22", "03100005", 100))), false);
        assertThatThrownBy(() -> parse(lines)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 2").hasMessageContaining("effective");
    }

    @Test
    void settlement_date_from_julian_day() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(entry("22", "03100005", 100))), false);
        // columns 76-78 (index 75..78) = julian day 320 = 15 Nov 2024 (leap year)
        List<String> withSettle = tamper(lines, 1, 75, 78, "320");
        assertThat(parse(withSettle).get(0).settlementDate()).isEqualTo(LocalDate.of(2024, 11, 15));
        assertThat(parse(lines).get(0).settlementDate()).isNull();
        // late December effective with early January julian day rolls into next year
        List<String> dec = assemble("241220", "241231", List.of(List.of(entry("22", "03100005", 100))), false);
        assertThat(parse(tamper(dec, 1, 75, 78, "002")).get(0).settlementDate()).isEqualTo(LocalDate.of(2025, 1, 2));
    }

    @Test
    void two_batches_in_one_file() {
        List<String> lines = assemble("241114", "241115", List.of(
                List.of(entry("22", "03100005", 100), entry("27", "02100002", 200)),
                List.of(entry("32", "07100003", 300))), false);
        List<NachaEntry> entries = parse(lines);
        assertThat(entries).extracting(NachaEntry::transactionCode).containsExactly("22", "27", "32");
        assertThat(entries).extracting(NachaEntry::amount)
                .containsExactly(new BigDecimal("1.00"), new BigDecimal("2.00"), new BigDecimal("3.00"));
        // a tampered second batch control names batch 2
        assertThatThrownBy(() -> parse(tamper(lines, 7, 32, 44, num(5, 12))))
                .hasMessageContaining("Batch 2 control").hasMessageContaining("Row 8");
    }

    @Test
    void multiple_addenda_on_one_entry_joined() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(
                entry("22", "03100005", 100, "INV-1", "ACME SUPPLIES LLC", true, "123456780000001"),
                addenda05("Invoice 0042"), addenda05("  PO 7788  "), addenda05("   "))), false);
        NachaEntry e = parse(lines).get(0);
        assertThat(e.addendaInfo()).isEqualTo("Invoice 0042 PO 7788");
        assertThat(parse(valid()).get(0).addendaInfo()).isEqualTo("Invoice 0042 payment");
        assertThat(parse(valid()).get(1).addendaInfo()).isNull();
    }

    @Test
    void return_addenda_with_other_entries_in_batch() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(
                entry("22", "03100005", 100),
                entry("26", "03100005", 200, "INV-2", "ACME SUPPLIES LLC", true, "123456780000009"),
                addendaCode("99", "R03"))), false);
        List<NachaEntry> entries = parse(lines);
        assertThat(entries).extracting(NachaEntry::isReturn).containsExactly(false, true);
        assertThat(entries.get(1).returnReasonCode()).isEqualTo("R03");
    }

    @Test
    void credit_and_debit_mapping() {
        for (String c : List.of("21", "22", "23", "24", "31", "32", "33", "34")) {
            NachaEntry e = of(c);
            assertThat(e.isCredit()).as(c).isTrue();
            assertThat(e.isDebit()).as(c).isFalse();
        }
        for (String c : List.of("26", "27", "28", "29", "36", "37", "38", "39")) {
            NachaEntry e = of(c);
            assertThat(e.isDebit()).as(c).isTrue();
            assertThat(e.isCredit()).as(c).isFalse();
        }
        assertThat(of("99").isCredit()).isFalse();
        assertThat(of("99").isDebit()).isFalse();
    }

    private static NachaEntry of(String code) {
        return new NachaEntry(code, BigDecimal.ZERO.setScale(2), "N", "I", "T", LocalDate.of(2024, 11, 15),
                false, null, "C", "D", null, null);
    }

    @Test
    void prenote_entries_kept_with_zero_amount() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(
                entry("23", "03100005", 0), entry("28", "02100002", 0), entry("22", "07100003", 500))), false);
        List<NachaEntry> entries = parse(lines);
        assertThat(entries).extracting(NachaEntry::transactionCode).containsExactly("23", "28", "22");
        assertThat(entries.get(0).amount()).isEqualTo(new BigDecimal("0.00"));
        assertThat(entries.get(0).isCredit()).isTrue();
        assertThat(entries.get(1).isDebit()).isTrue();
    }

    @Test
    void unknown_transaction_code_rejected() {
        List<String> lines = assemble("241114", "241115", List.of(List.of(entry("55", "03100005", 100))), false);
        assertThatThrownBy(() -> parse(lines)).hasMessageContaining("Row 3").hasMessageContaining("transaction code");
    }

    @Test
    void non_numeric_amount_rejected_with_line_number() {
        assertThatThrownBy(() -> parse(tamper(valid(), 2, 29, 39, "00001X5000")))
                .hasMessageContaining("Row 3").hasMessageContaining("amount");
    }

    @Test
    void empty_file_gives_clear_error() {
        assertThatThrownBy(() -> NachaParser.parse(new ByteArrayInputStream(new byte[0])))
                .isInstanceOf(ImportParseException.class).hasMessageContaining("empty");
        assertThatThrownBy(() -> NachaParser.parse(new ByteArrayInputStream("\n\n".getBytes())))
                .isInstanceOf(ImportParseException.class).hasMessageContaining("empty");
    }

    @Test
    void garbage_file_gives_clear_error() {
        assertThatThrownBy(() -> NachaParser.parse(new ByteArrayInputStream("hello, this is not an ACH file".getBytes())))
                .isInstanceOf(ImportParseException.class).hasMessageContaining("Row 1").hasMessageContaining("94");
        String ninetyFour = "X".repeat(94);
        assertThatThrownBy(() -> NachaParser.parse(new ByteArrayInputStream(ninetyFour.getBytes())))
                .hasMessageContaining("Row 1").hasMessageContaining("record type");
    }

    @Test
    void file_must_start_with_header_and_contain_file_control() {
        List<String> noHeader = new ArrayList<>(valid());
        noHeader.remove(0);
        assertThatThrownBy(() -> parse(noHeader)).hasMessageContaining("Row 1").hasMessageContaining("file header");
        List<String> noControl = new ArrayList<>(valid());
        noControl.remove(6);
        assertThatThrownBy(() -> parse(noControl)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("file control");
    }

    @Test
    void blank_line_inside_file_rejected() {
        List<String> lines = new ArrayList<>(valid());
        lines.add(3, "");
        assertThatThrownBy(() -> parse(lines)).hasMessageContaining("Row 4").hasMessageContaining("blank");
    }

    @Test
    void unclosed_batch_rejected() {
        List<String> lines = new ArrayList<>(valid());
        lines.remove(5);
        assertThatThrownBy(() -> parse(lines)).isInstanceOf(ImportParseException.class)
                .hasMessageContaining("batch").hasMessageContaining("not closed");
    }
}
