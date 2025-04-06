package com.openreconcile.export;

import com.openreconcile.profile.ColumnSpec;
import com.openreconcile.profile.ExportField;
import com.openreconcile.profile.OutputProfile;
import com.openreconcile.profile.ProfileFormat;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.CreationHelper;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.WorkbookUtil;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

/**
 * Writes rows as an Excel sheet: XLS (HSSF) or XLSX (SXSSF, a streaming writer that keeps 200 rows in memory, so
 * 50,000 rows and more do not blow the heap).
 *
 * <p>Dates are real date cells whose number format is the profile's date format translated to Excel (y, M and d
 * become y, m and d). Amounts are numeric cells with the format {@code 0.00##}. A number with more than 15
 * significant digits would be rounded by Excel's doubles, so it is written as exact text instead. Currency and
 * the other text fields are text cells. Text starting with = + - @ tab or CR (formula injection) keeps its
 * original value and gets the quote prefix cell style, so Excel shows it as text and never evaluates it. Delimiter, encoding and decimal separator do not apply to Excel files.
 *
 * <p>XLS holds at most 65,536 rows. More than {@value #XLS_MAX_ROWS} data rows fail with a message that suggests XLSX.
 */
final class XlsWriter {
    static final int XLS_MAX_ROWS = 65_535;
    private static final int WINDOW = 200;

    private XlsWriter() {}

    static void write(OutputProfile p, List<ExportRow> rows, OutputStream out) throws IOException {
        boolean xlsx = p.getFormat() == ProfileFormat.XLSX;
        if (!xlsx && rows.size() > XLS_MAX_ROWS) {
            throw ExportException.unprocessable("TOO_MANY_ROWS", "this export has " + rows.size()
                    + " rows but an XLS file holds at most 65,535. Use an XLSX profile instead.");
        }
        Workbook wb = xlsx ? new SXSSFWorkbook(WINDOW) : new HSSFWorkbook();
        try {
            if (wb instanceof SXSSFWorkbook sx) sx.setCompressTempFiles(true);
            fill(wb, p, rows);
            wb.write(out);
            out.flush();
        } finally {
            try {
                wb.close();
            } finally {
                if (wb instanceof SXSSFWorkbook sx) sx.dispose();
            }
        }
    }

    private static void fill(Workbook wb, OutputProfile p, List<ExportRow> rows) {
        Sheet sheet = wb.createSheet(sheetName(p.getName()));
        CreationHelper helper = wb.getCreationHelper();
        CellStyle dateStyle = wb.createCellStyle();
        dateStyle.setDataFormat(helper.createDataFormat().getFormat(excelDateFormat(p.getDateFormat())));
        CellStyle amountStyle = wb.createCellStyle();
        amountStyle.setDataFormat(helper.createDataFormat().getFormat("0.00##"));
        CellStyle quoteStyle = wb.createCellStyle();
        quoteStyle.setQuotePrefixed(true);
        CellStyle headerStyle = wb.createCellStyle();
        Font bold = wb.createFont();
        bold.setBold(true);
        headerStyle.setFont(bold);
        CellStyle headerQuoteStyle = wb.createCellStyle();
        headerQuoteStyle.setFont(bold);
        headerQuoteStyle.setQuotePrefixed(true);

        List<ColumnSpec> cols = p.getColumns();
        ExportField[] fields = cols.stream().map(ColumnSpec::exportField).toArray(ExportField[]::new);
        for (int i = 0; i < fields.length; i++) {
            int chars = switch (fields[i].kind()) {
                case DATE -> 14;
                case AMOUNT -> 18;
                case TEXT -> Math.min(60, Math.max(22, cols.get(i).label().length() + 2));
            };
            sheet.setColumnWidth(i, chars * 256);
        }
        int r = 0;
        if (p.isHeader()) {
            Row h = sheet.createRow(r++);
            for (int i = 0; i < cols.size(); i++) {
                Cell c = h.createCell(i);
                String label = cols.get(i).label();
                c.setCellValue(label);
                c.setCellStyle(Cells.risky(label) ? headerQuoteStyle : headerStyle);
            }
        }
        for (ExportRow row : rows) {
            Row x = sheet.createRow(r++);
            for (int i = 0; i < fields.length; i++) {
                Object v = row.value(fields[i]);
                Cell c = x.createCell(i);
                if (v == null) {
                    c.setCellValue("");
                } else if (v instanceof LocalDate d) {
                    c.setCellValue(d);
                    c.setCellStyle(dateStyle);
                } else if (v instanceof BigDecimal b) {
                    if (b.stripTrailingZeros().precision() > 15) {
                        c.setCellValue(Cells.plain(b));
                    } else {
                        c.setCellValue(b.doubleValue());
                        c.setCellStyle(amountStyle);
                    }
                } else {
                    String t = (String) v;
                    c.setCellValue(t);
                    if (Cells.risky(t)) c.setCellStyle(quoteStyle);
                }
            }
        }
    }

    /** Java date pattern (y, M, d and separators only, see OutputProfileService) to an Excel number format. */
    static String excelDateFormat(String javaPattern) {
        return javaPattern.replace('M', 'm').replace('Y', 'y').replace('D', 'd');
    }

    /** At most 31 characters, none of the characters Excel forbids, never blank. */
    static String sheetName(String profileName) {
        String s = profileName == null ? "" : profileName.replaceAll("[\\p{Cntrl}]", " ").trim();
        if (s.isEmpty()) return "Export";
        s = WorkbookUtil.createSafeSheetName(s.replaceAll("\\s+", "-"));
        s = s.replaceAll("^'+|'+$", "");
        if (s.length() > 31) s = s.substring(0, 31);
        return s.isBlank() ? "Export" : s;
    }
}
