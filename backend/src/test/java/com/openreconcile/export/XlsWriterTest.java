package com.openreconcile.export;

import static com.openreconcile.export.Rows.profile;
import static com.openreconcile.export.Rows.row;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.ProfileFormat;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class XlsWriterTest {
    private static Workbook write(OutputProfile p, List<ExportRow> rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        XlsWriter.write(p, rows, out);
        return WorkbookFactory.create(new ByteArrayInputStream(out.toByteArray()));
    }

    @ParameterizedTest
    @EnumSource(value = ProfileFormat.class, names = {"XLS", "XLSX"})
    void cells_have_real_types_in_profile_order(ProfileFormat f) throws Exception {
        OutputProfile p = profile(f, "PAYMENT_DATE", "Date", "PAYER", "Who", "APPLIED_AMOUNT", "Amt", "CURRENCY", "Cur");
        p.setDateFormat("dd/MM/yyyy");
        try (Workbook wb = write(p, List.of(row(1, "Asha", "-25.5"), row(2, "Ravi", "1000.1234")))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Date");
            assertThat(s.getRow(0).getCell(2).getStringCellValue()).isEqualTo("Amt");
            Cell date = s.getRow(1).getCell(0);
            assertThat(date.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(date)).isTrue();
            assertThat(date.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.of(2025, 1, 5));
            assertThat(date.getCellStyle().getDataFormatString()).isEqualTo("dd/mm/yyyy");
            assertThat(s.getRow(1).getCell(1).getStringCellValue()).isEqualTo("Asha");
            assertThat(s.getRow(1).getCell(2).getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(s.getRow(1).getCell(2).getNumericCellValue()).isEqualTo(-25.5);
            assertThat(s.getRow(2).getCell(2).getNumericCellValue()).isEqualTo(1000.1234);
            assertThat(s.getRow(2).getCell(3).getStringCellValue()).isEqualTo("INR");
            assertThat(s.getLastRowNum()).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ProfileFormat.class, names = {"XLS", "XLSX"})
    void formula_looking_text_is_neutralized_but_numbers_are_not(ProfileFormat f) throws Exception {
        OutputProfile p = profile(f, "PAYER", "=Who", "APPLIED_AMOUNT", "Amt");
        try (Workbook wb = write(p, List.of(row(1, "=HYPERLINK(\"http://x\",\"y\")", "-2"), row(2, "-2+3", "3")))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEqualTo("=Who");
            assertThat(s.getRow(0).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(wb.getFontAt(s.getRow(0).getCell(0).getCellStyle().getFontIndex()).getBold()).isTrue();
            assertThat(wb.getFontAt(s.getRow(0).getCell(1).getCellStyle().getFontIndex()).getBold()).isTrue();
            assertThat(s.getRow(1).getCell(0).getCellType()).isEqualTo(CellType.STRING);
            assertThat(s.getRow(1).getCell(0).getStringCellValue()).isEqualTo("=HYPERLINK(\"http://x\",\"y\")");
            assertThat(s.getRow(1).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(s.getRow(2).getCell(0).getStringCellValue()).isEqualTo("-2+3");
            assertThat(s.getRow(2).getCell(0).getCellStyle().getQuotePrefixed()).isTrue();
            assertThat(s.getRow(1).getCell(1).getCellStyle().getQuotePrefixed()).isFalse();
            assertThat(s.getRow(1).getCell(1).getNumericCellValue()).isEqualTo(-2.0);
        }
    }

    @ParameterizedTest
    @EnumSource(value = ProfileFormat.class, names = {"XLS", "XLSX"})
    void no_header_and_no_cells_for_missing_values(ProfileFormat f) throws Exception {
        OutputProfile p = profile(f, "MATCH_CASE", "Case");
        p.setHeader(false);
        ExportRow r = new ExportRow(1, LocalDate.of(2025, 1, 5), null, null, "C", "N", "I", BigDecimal.ONE, BigDecimal.ONE, "INR", null, "EXPORTED");
        try (Workbook wb = write(p, List.of(r))) {
            Sheet s = wb.getSheetAt(0);
            assertThat(s.getLastRowNum()).isEqualTo(0);
            assertThat(s.getRow(0).getCell(0).getStringCellValue()).isEmpty();
        }
    }

    @Test
    void an_amount_with_more_than_15_digits_is_written_as_exact_text_not_a_rounded_double() throws Exception {
        OutputProfile p = profile(ProfileFormat.XLSX, "APPLIED_AMOUNT", "Amt");
        try (Workbook wb = write(p, List.of(row(1, "x", "12345678901234.1234")))) {
            Cell c = wb.getSheetAt(0).getRow(1).getCell(0);
            assertThat(c.getCellType()).isEqualTo(CellType.STRING);
            assertThat(c.getStringCellValue()).isEqualTo("12345678901234.1234");
        }
    }

    @Test
    void the_sheet_name_follows_excels_rules() throws Exception {
        OutputProfile p = profile(ProfileFormat.XLSX, "PAYER", "Who");
        p.setName("Bad/name:with*chars?[x]\\ and a very long tail that exceeds thirty one");
        try (Workbook wb = write(p, List.of(row(1, "x", "1")))) {
            String n = wb.getSheetName(0);
            assertThat(n.length()).isLessThanOrEqualTo(31);
            assertThat(n).isNotEmpty().doesNotContain("/", ":", "*", "?", "[", "]", "\\");
        }
        p.setName("   ");
        try (Workbook wb = write(p, List.of(row(1, "x", "1")))) {
            assertThat(wb.getSheetName(0)).isEqualTo("Export");
        }
    }

    private static List<ExportRow> many(int n) {
        List<ExportRow> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) rows.add(row(i + 1, "P", "1"));
        return rows;
    }

    @Test
    void xls_fails_clearly_above_65535_rows_and_accepts_exactly_that_many() throws Exception {
        OutputProfile p = profile(ProfileFormat.XLS, "PAYER", "Who");
        assertThatThrownBy(() -> XlsWriter.write(p, many(65_536), new ByteArrayOutputStream()))
                .isInstanceOf(ExportException.class).hasMessageContaining("65,535").hasMessageContaining("XLSX");
        try (Workbook wb = write(p, many(65_535))) {
            assertThat(wb.getSheetAt(0).getLastRowNum()).isEqualTo(65_535);
        }
    }
}
