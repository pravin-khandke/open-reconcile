package com.openreconcile.ingest;

import static com.openreconcile.profile.CanonicalField.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import com.openreconcile.profile.ProfileFormat;
import com.openreconcile.profile.ProfileKind;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

class TabularParserTest {
    private static final Path SAMPLES = Path.of("..", "sample-data");

    private static final Map<CanonicalField, String> IN_MAP = Map.of(
            DATE, "Txn Date", NARRATION, "Narration", UTR, "UTR", CHEQUE_NO, "Cheque No", AMOUNT, "Amount",
            CURRENCY, "Currency");

    private static InputProfile csv(String delimiter, boolean header, String dateFormat, Map<CanonicalField, String> map) {
        return new InputProfile("p", ProfileKind.BANK_STATEMENT, ProfileFormat.CSV, delimiter, header, dateFormat, map);
    }

    private static InputProfile excel(ProfileFormat f) {
        return new InputProfile("x", ProfileKind.BANK_STATEMENT, f, null, true, "dd/MM/yyyy", IN_MAP);
    }

    private static InputStream bytes(String s) {
        return new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void indian_sample_csv_parses_with_correct_amounts() throws IOException {
        try (InputStream in = Files.newInputStream(SAMPLES.resolve("in-bank-statement.csv"))) {
            var rows = TabularParser.parse(in, csv(",", true, "dd/MM/yyyy", IN_MAP));
            assertThat(rows).hasSize(5);
            assertThat(rows.get(0)).containsEntry(DATE, "28/09/2025").containsEntry(AMOUNT, "1,25,000.50")
                    .containsEntry(UTR, "SAMPLEBK0001234567").containsEntry(CHEQUE_NO, "")
                    .containsEntry(NARRATION, "NEFT-SAMPLEBK0001234567-MEHTA TRADERS, PUNE");
            assertThat(NumberDateParsing.parseAmount(rows.get(0).get(AMOUNT))).isEqualTo("125000.50");
            assertThat(NumberDateParsing.parseAmount(rows.get(3).get(AMOUNT))).isEqualTo("4567890.25");
            assertThat(rows.get(2)).containsEntry(CHEQUE_NO, "000123");
        }
    }

    @Test
    void us_sample_csv_parses() throws IOException {
        var map = Map.of(DATE, "Posting Date", NARRATION, "Description", AMOUNT, "Amount", CURRENCY, "Currency",
                CHEQUE_NO, "Check Number");
        try (InputStream in = Files.newInputStream(SAMPLES.resolve("us-bank-statement.csv"))) {
            var rows = TabularParser.parse(in, csv(",", true, "MM/dd/yyyy", map));
            assertThat(rows).hasSize(5);
            assertThat(NumberDateParsing.parseDate(rows.get(0).get(DATE), "MM/dd/yyyy")).isEqualTo(LocalDate.of(2025, 9, 28));
            assertThat(NumberDateParsing.parseAmount(rows.get(0).get(AMOUNT))).isEqualTo("1250.50");
            assertThat(NumberDateParsing.parseAmount(rows.get(4).get(AMOUNT))).isEqualTo("-500.00");
            assertThat(rows.get(0).get(NARRATION)).isEqualTo("ACH CREDIT, ORCHARD SUPPLY CO");
        }
    }

    @Test
    void csv_with_bom_and_semicolon_parses() {
        String text = "﻿Txn Date;Narration;UTR;Cheque No;Amount;Currency\n"
                + "28/09/2025;NEFT payment;UTR1;;1,25,000.50;INR\n";
        var rows = TabularParser.parse(bytes(text), csv(";", true, "dd/MM/yyyy", IN_MAP));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry(DATE, "28/09/2025");
        assertThat(NumberDateParsing.parseAmount(rows.get(0).get(AMOUNT))).isEqualTo("125000.50");
    }

    @Test
    void missing_mapped_column_gives_clear_error() {
        String text = "Txn Date,Narration\n28/09/2025,x\n";
        assertThatThrownBy(() -> TabularParser.parse(bytes(text), csv(",", true, "dd/MM/yyyy", Map.of(AMOUNT, "Amount"))))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Amount");
    }

    @Test
    void header_match_ignores_case_and_spaces() {
        var rows = TabularParser.parse(bytes("  amount ,Txn Date\n5.00,28/09/2025\n"),
                csv(",", true, "dd/MM/yyyy", Map.of(AMOUNT, "Amount")));
        assertThat(rows).singleElement().satisfies(r -> assertThat(r).containsEntry(AMOUNT, "5.00"));
    }

    @Test
    void quoted_delimiter_and_embedded_newline_stay_in_one_field() {
        String text = "Narration,Amount\n\"line one, with comma\nline two\",\"1,250.50\"\nnext,3.00\n";
        var rows = TabularParser.parse(bytes(text), csv(",", true, "dd/MM/yyyy", Map.of(NARRATION, "Narration", AMOUNT, "Amount")));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry(NARRATION, "line one, with comma\nline two").containsEntry(AMOUNT, "1,250.50");
        assertThat(rows.get(1)).containsEntry(NARRATION, "next");
    }

    @Test
    void headerless_file_maps_by_one_based_column_number() {
        String text = "28/09/2025,1,25,000.50,x\n".replace("1,25,000.50", "\"1,25,000.50\"");
        var rows = TabularParser.parse(bytes(text + "29/09/2025,\"5.00\",y\n"),
                csv(",", false, "dd/MM/yyyy", Map.of(DATE, "1", AMOUNT, "2", NARRATION, "3")));
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry(DATE, "28/09/2025").containsEntry(AMOUNT, "1,25,000.50").containsEntry(NARRATION, "x");
    }

    @Test
    void headerless_profile_with_non_numeric_column_is_rejected() {
        assertThatThrownBy(() -> TabularParser.parse(bytes("a,b\n"), csv(",", false, "dd/MM/yyyy", Map.of(AMOUNT, "Amount"))))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Amount");
    }

    @Test
    void values_are_trimmed_and_trailing_blank_lines_ignored() {
        var rows = TabularParser.parse(bytes("Amount\n  5.00  \n\n\n"), csv(",", true, "dd/MM/yyyy", Map.of(AMOUNT, "Amount")));
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry(AMOUNT, "5.00");
    }

    // ---- Excel ----

    private static byte[] workbook(Workbook wb) throws IOException {
        CellStyle dateStyle = wb.createCellStyle();
        dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("dd-mmm-yy"));
        Sheet sheet = wb.createSheet("Statement");
        String[] header = {"Txn Date", "Narration", "UTR", "Cheque No", "Amount", "Currency"};
        Row h = sheet.createRow(0);
        for (int i = 0; i < header.length; i++) h.createCell(i).setCellValue(header[i]);
        // row 2: date cell, text, numeric UTR, empty cheque, decimal amount
        Row r1 = sheet.createRow(1);
        Cell d = r1.createCell(0);
        d.setCellValue(java.sql.Date.valueOf(LocalDate.of(2025, 9, 28)));
        d.setCellStyle(dateStyle);
        r1.createCell(1).setCellValue("NEFT-MEHTA TRADERS");
        r1.createCell(2).setCellValue(527100123456.0);
        r1.createCell(4).setCellValue(125000.5);
        r1.createCell(5).setCellValue("INR");
        // row 3: text date, whole-number amount with big magnitude, negative decimal in cheque column
        Row r2 = sheet.createRow(2);
        r2.createCell(0).setCellValue("29/09/2025");
        r2.createCell(1).setCellValue("  UPI LOTUS  ");
        r2.createCell(2).setCellValue("UTR2");
        r2.createCell(3).setBlank();
        r2.createCell(4).setCellValue(12345678901.0);
        r2.createCell(5).setCellValue("INR");
        // row 4: small decimals and negative
        Row r3 = sheet.createRow(3);
        r3.createCell(0).setCellValue("30/09/2025");
        r3.createCell(4).setCellValue(-0.07);
        if (wb instanceof HSSFWorkbook hssf) hssf.createInformationProperties();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        wb.close();
        return out.toByteArray();
    }

    private static List<Map<CanonicalField, String>> parseExcel(byte[] data, ProfileFormat f) {
        return TabularParser.parse(new ByteArrayInputStream(data), excel(f));
    }

    @Test
    void xlsx_numeric_and_date_cells_come_through_like_csv() throws IOException {
        var rows = parseExcel(workbook(new XSSFWorkbook()), ProfileFormat.XLSX);
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry(DATE, "28/09/2025").containsEntry(NARRATION, "NEFT-MEHTA TRADERS")
                .containsEntry(UTR, "527100123456").containsEntry(CHEQUE_NO, "").containsEntry(AMOUNT, "125000.5")
                .containsEntry(CURRENCY, "INR");
        assertThat(rows.get(1)).containsEntry(DATE, "29/09/2025").containsEntry(NARRATION, "UPI LOTUS")
                .containsEntry(AMOUNT, "12345678901");
        assertThat(rows.get(2)).containsEntry(AMOUNT, "-0.07").containsEntry(UTR, "").containsEntry(CURRENCY, "");
        assertThat(rows.stream().flatMap(r -> java.util.stream.Stream.of(r.get(AMOUNT), r.get(UTR)))).noneMatch(v -> v.contains("E"));
    }

    @Test
    void xlsx_and_xls_parse_same_rows() throws IOException {
        var xlsx = parseExcel(workbook(new XSSFWorkbook()), ProfileFormat.XLSX);
        var xls = parseExcel(workbook(new HSSFWorkbook()), ProfileFormat.XLS);
        assertThat(xls).isEqualTo(xlsx);
        assertThat(xls).hasSize(3);
    }

    @Test
    void excel_and_csv_carry_the_same_strings() throws IOException {
        var xlsx = parseExcel(workbook(new XSSFWorkbook()), ProfileFormat.XLSX);
        String csv = "Txn Date,Narration,UTR,Cheque No,Amount,Currency\n"
                + "28/09/2025,NEFT-MEHTA TRADERS,527100123456,,125000.5,INR\n";
        var fromCsv = TabularParser.parse(bytes(csv), csv(",", true, "dd/MM/yyyy", IN_MAP));
        assertThat(fromCsv.get(0)).isEqualTo(xlsx.get(0));
    }

    @Test
    void excel_missing_mapped_column_gives_clear_error() throws IOException {
        var p = new InputProfile("x", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(PAYER, "Payer Name"));
        assertThatThrownBy(() -> TabularParser.parse(new ByteArrayInputStream(workbook(new XSSFWorkbook())), p))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Payer Name");
    }

    @Test
    void garbage_excel_bytes_give_clear_error() {
        assertThatThrownBy(() -> TabularParser.parse(bytes("not an excel file"), excel(ProfileFormat.XLSX)))
                .isInstanceOf(ImportParseException.class);
    }

    // ---- Fix round 1 ----

    @Test
    void csv_backslash_is_not_an_escape_character() {
        String text = "Narration,Amount\n\"NEFT A\\\",5.00\n\"two \\\\ slashes\",6.00\nlater,7.00\n";
        var rows = TabularParser.parse(bytes(text), csv(",", true, "dd/MM/yyyy", Map.of(NARRATION, "Narration", AMOUNT, "Amount")));
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0)).containsEntry(NARRATION, "NEFT A\\").containsEntry(AMOUNT, "5.00");
        assertThat(rows.get(1)).containsEntry(NARRATION, "two \\\\ slashes");
        assertThat(rows.get(2)).containsEntry(NARRATION, "later").containsEntry(AMOUNT, "7.00");
    }

    private static byte[] errorWorkbook(boolean formulaInAmount) throws IOException {
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sh = wb.createSheet("S");
            Row h = sh.createRow(0);
            h.createCell(0).setCellValue("Amount");
            h.createCell(1).setCellValue("Notes");
            Row r = sh.createRow(1);
            r.createCell(0).setCellValue(250.5);
            r.createCell(1).setCellFormula("1/0");
            Row r2 = sh.createRow(2);
            if (formulaInAmount) r2.createCell(0).setCellFormula("A2*2");
            else r2.createCell(0).setCellFormula("1/0");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            return out.toByteArray();
        }
    }

    @Test
    void excel_error_cell_in_unmapped_column_is_ignored() throws IOException {
        var p = new InputProfile("x", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(AMOUNT, "Amount"));
        var rows = TabularParser.parse(new ByteArrayInputStream(errorWorkbook(true)), p);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry(AMOUNT, "250.5");
    }

    @Test
    void excel_formula_in_mapped_column_returns_computed_value() throws IOException {
        var p = new InputProfile("x", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(AMOUNT, "Amount"));
        var rows = TabularParser.parse(new ByteArrayInputStream(errorWorkbook(true)), p);
        assertThat(rows.get(1)).containsEntry(AMOUNT, "501");
    }

    @Test
    void excel_error_cell_in_mapped_column_names_row_and_header() throws IOException {
        var p = new InputProfile("x", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(AMOUNT, "Amount"));
        assertThatThrownBy(() -> TabularParser.parse(new ByteArrayInputStream(errorWorkbook(false)), p))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 3")
                .hasMessageContaining("'Amount'");
    }

    @Test
    void excel_unevaluable_formula_in_mapped_column_raises_import_error() throws IOException {
        byte[] data;
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet sh = wb.createSheet("S");
            sh.createRow(0).createCell(0).setCellValue("Amount");
            sh.createRow(1).createCell(0).setCellFormula("[1]Sheet1!A1");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            data = out.toByteArray();
        }
        var p = new InputProfile("x", ProfileKind.BANK_STATEMENT, ProfileFormat.XLSX, null, true, "dd/MM/yyyy",
                Map.of(AMOUNT, "Amount"));
        assertThatThrownBy(() -> TabularParser.parse(new ByteArrayInputStream(data), p))
                .isInstanceOf(ImportParseException.class)
                .hasMessageContaining("Row 2")
                .hasMessageContaining("'Amount'");
    }
}
