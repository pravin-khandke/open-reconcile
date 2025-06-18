package com.openreconcile.export;

import static com.openreconcile.export.Rows.csv;
import static com.openreconcile.export.Rows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.profile.OutputProfile;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvWriterTest {
    private static byte[] bytes(OutputProfile p, List<ExportRow> rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CsvWriter.write(p, rows, out);
        return out.toByteArray();
    }

    private static String text(OutputProfile p, List<ExportRow> rows) throws Exception {
        return new String(bytes(p, rows), Charset.forName(p.getEncoding()));
    }

    @Test
    void columns_follow_the_profile_order_and_labels_with_crlf_line_endings() throws Exception {
        OutputProfile p = csv("APPLIED_AMOUNT", "Amt", "PAYER", "Who", "INVOICE_NO", "Inv");
        String out = text(p, List.of(row(1, "Asha", "100.5")));
        assertThat(out).isEqualTo("Amt,Who,Inv\r\n100.50,Asha,INV-1\r\n");
    }

    @Test
    void the_header_can_be_switched_off() throws Exception {
        OutputProfile p = csv("PAYER", "Who");
        p.setHeader(false);
        assertThat(text(p, List.of(row(1, "Asha", "1")))).isEqualTo("Asha\r\n");
    }

    @Test
    void values_with_quotes_delimiters_and_newlines_are_quoted_per_rfc_4180() throws Exception {
        OutputProfile p = csv("PAYER", "Who", "INVOICE_NO", "Inv");
        String out = text(p, List.of(row(1, "Smith, \"Bob\"\r\nJr", "1")));
        assertThat(out).isEqualTo("Who,Inv\r\n\"Smith, \"\"Bob\"\"\r\nJr\",INV-1\r\n");
        ExportRow lf = row(2, "two\nlines", "1");
        assertThat(text(p, List.of(lf))).contains("\"two\nlines\"");
        assertThat(text(p, List.of(row(3, "plain", "1")))).contains("plain,INV-3");
    }

    @Test
    void a_tab_or_semicolon_delimiter_is_honored_and_only_that_delimiter_triggers_quoting() throws Exception {
        OutputProfile p = csv("PAYER", "Who", "INVOICE_NO", "Inv");
        p.setDelimiter(";");
        assertThat(text(p, List.of(row(1, "a,b;c", "1")))).isEqualTo("Who;Inv\r\n\"a,b;c\";INV-1\r\n");
        p.setDelimiter("\t");
        assertThat(text(p, List.of(row(1, "a,b;c", "1")))).isEqualTo("Who\tInv\r\na,b;c\tINV-1\r\n");
        p.setDelimiter("|");
        assertThat(text(p, List.of(row(1, "a|b", "1")))).isEqualTo("Who|Inv\r\n\"a|b\"|INV-1\r\n");
    }

    @Test
    void dates_use_the_profile_date_format() throws Exception {
        OutputProfile p = csv("PAYMENT_DATE", "Date");
        p.setDateFormat("dd/MM/yyyy");
        assertThat(text(p, List.of(row(1, "x", "1")))).isEqualTo("Date\r\n05/01/2025\r\n");
    }

    @Test
    void amounts_are_exact_plain_strings_with_the_profile_decimal_separator() throws Exception {
        OutputProfile p = csv("APPLIED_AMOUNT", "A", "PAYMENT_AMOUNT", "P");
        ExportRow r = new ExportRow(1, LocalDate.of(2025, 1, 5), "R", "x", "C", "N", "I", new BigDecimal("12345678901234.1234"),
                new BigDecimal("1000000.0000"), "INR", "EXACT", "EXPORTED");
        assertThat(text(p, List.of(r))).isEqualTo("A,P\r\n12345678901234.1234,1000000.00\r\n");
        ExportRow tiny = new ExportRow(1, LocalDate.of(2025, 1, 5), "R", "x", "C", "N", "I", new BigDecimal("0E-4"),
                new BigDecimal("1E+3"), "INR", "EXACT", "EXPORTED");
        assertThat(text(p, List.of(tiny))).isEqualTo("A,P\r\n0.00,1000.00\r\n");
        p.setDelimiter(";");
        p.setDecimalSeparator(",");
        assertThat(text(p, List.of(r))).isEqualTo("A;P\r\n12345678901234,1234;1000000,00\r\n");
    }

    @Test
    void a_negative_amount_is_a_plain_number_and_formula_looking_text_is_neutralized() throws Exception {
        OutputProfile p = csv("PAYER", "Who", "APPLIED_AMOUNT", "A", "PAYMENT_REF", "Ref");
        ExportRow neg = row(1, "=HYPERLINK(\"http://x\",\"y\")", "-25.50");
        String out = text(p, List.of(neg, row(2, "-2+3", "5"), row(3, "+1", "5"), row(4, "@SUM(A1)", "5"), row(5, "\tx", "5"), row(6, "\rx", "5")));
        assertThat(out).contains("\"'=HYPERLINK(\"\"http://x\"\",\"\"y\"\")\",-25.50,REF1");
        assertThat(out).contains("'-2+3,5.00,REF2");
        assertThat(out).contains("'+1,5.00");
        assertThat(out).contains("'@SUM(A1),5.00");
        assertThat(out).contains("'\tx,5.00");
        assertThat(out).contains("\"'\rx\",5.00");
    }

    @Test
    void header_labels_are_neutralized_too_and_dates_are_not() throws Exception {
        OutputProfile p = csv("PAYMENT_DATE", "=Date", "PAYER", "Who");
        assertThat(text(p, List.of(row(1, "x", "1")))).startsWith("'=Date,Who\r\n2025-01-05,x");
    }

    @Test
    void missing_values_are_empty_cells() throws Exception {
        OutputProfile p = csv("PAYER", "Who", "MATCH_CASE", "Case");
        ExportRow r = new ExportRow(1, LocalDate.of(2025, 1, 5), null, null, "C", "N", "I", BigDecimal.ONE, BigDecimal.ONE, "INR", null, "EXPORTED");
        assertThat(text(p, List.of(r))).isEqualTo("Who,Case\r\n,\r\n");
    }

    @Test
    void utf8_keeps_devanagari_and_can_write_a_bom() throws Exception {
        OutputProfile p = csv("PAYER", "Who");
        p.setUtf8Bom(true);
        byte[] b = bytes(p, List.of(row(1, "अशोक", "1")));
        assertThat(b[0]).isEqualTo((byte) 0xEF);
        assertThat(b[1]).isEqualTo((byte) 0xBB);
        assertThat(b[2]).isEqualTo((byte) 0xBF);
        assertThat(new String(b, 3, b.length - 3, StandardCharsets.UTF_8)).contains("अशोक");
    }

    @Test
    void utf16le_is_honored_with_an_optional_bom() throws Exception {
        OutputProfile p = csv("PAYER", "Who");
        p.setEncoding("UTF-16LE");
        assertThat(new String(bytes(p, List.of(row(1, "A", "1"))), StandardCharsets.UTF_16LE)).isEqualTo("Who\r\nA\r\n");
        p.setUtf8Bom(true);
        byte[] b = bytes(p, List.of(row(1, "A", "1")));
        assertThat(b[0]).isEqualTo((byte) 0xFF);
        assertThat(b[1]).isEqualTo((byte) 0xFE);
    }

    @Test
    void latin1_encodes_representable_characters() throws Exception {
        OutputProfile p = csv("PAYER", "Who");
        p.setEncoding("ISO-8859-1");
        byte[] b = bytes(p, List.of(row(1, "José", "1")));
        assertThat(new String(b, StandardCharsets.ISO_8859_1)).contains("José");
        assertThat(b).contains((byte) 0xE9);
    }

    @Test
    void a_character_the_encoding_cannot_represent_fails_the_export_and_names_the_payment() {
        for (String enc : new String[] {"ISO-8859-1", "windows-1252"}) {
            OutputProfile p = csv("PAYER", "Who");
            p.setEncoding(enc);
            assertThatThrownBy(() -> bytes(p, List.of(row(1, "ok", "1"), row(42, "अशोक", "1"))))
                    .isInstanceOf(ExportException.class)
                    .hasMessageContaining("payment 42")
                    .hasMessageContaining(enc)
                    .hasMessageContaining("UTF-8");
        }
    }

    @Test
    void an_unencodable_character_in_a_unicode_profile_does_not_suggest_utf8() {
        OutputProfile p = csv("PAYER", "Who");
        assertThatThrownBy(() -> bytes(p, List.of(row(7, "lone\uD800surrogate", "1"))))
                .isInstanceOf(ExportException.class).hasMessageContaining("payment 7").hasMessageContaining("UTF-8")
                .hasMessageContaining("invalid").hasMessageNotContaining("Use a profile");
    }
}
