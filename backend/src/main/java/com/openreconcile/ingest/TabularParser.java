package com.openreconcile.ingest;

import com.opencsv.CSVParser;
import com.opencsv.CSVParserBuilder;
import com.opencsv.CSVReader;
import com.opencsv.CSVReaderBuilder;
import com.opencsv.exceptions.CsvValidationException;
import com.openreconcile.profile.CanonicalField;
import com.openreconcile.profile.InputProfile;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * Reads CSV, XLS and XLSX into raw trimmed strings keyed by canonical field. Excel numbers and
 * dates are rendered the way a CSV export would carry them: plain decimals with no exponent, and
 * dates in the profile's date format. Fields that are mapped always appear (empty string when the
 * cell is missing). Rows keep file order and interior blank rows are kept so that list index plus
 * the first data row number gives the file row. Trailing blank rows are dropped. Only the first
 * sheet of a workbook is read.
 */
public final class TabularParser {
    /** Marks an Excel cell that holds an error or could not be evaluated. Only raised if the column is mapped. */
    private static final String ERROR_PREFIX = "\u0000error:";

    private TabularParser() {}

    public static List<Map<CanonicalField, String>> parse(InputStream in, InputProfile p) {
        List<List<String>> rows = switch (p.getFormat()) {
            case CSV -> readCsv(in, p);
            case XLS, XLSX -> readExcel(in, p);
        };
        while (!rows.isEmpty() && rows.get(rows.size() - 1).stream().allMatch(String::isEmpty)) {
            rows.remove(rows.size() - 1);
        }
        return map(rows, p);
    }

    private static List<Map<CanonicalField, String>> map(List<List<String>> rows, InputProfile p) {
        Map<CanonicalField, Integer> index = new EnumMap<>(CanonicalField.class);
        int start = 0;
        if (p.isHasHeader()) {
            List<String> header = rows.isEmpty() ? List.of() : rows.get(0);
            for (var e : p.getColumnMap().entrySet()) {
                String wanted = e.getValue() == null ? "" : e.getValue().trim();
                int i = -1;
                for (int c = 0; c < header.size() && i < 0; c++) {
                    if (header.get(c).equalsIgnoreCase(wanted)) i = c;
                }
                if (i < 0) {
                    throw new ImportParseException("mapped column not found in header row for " + e.getKey(),
                            1, e.getValue());
                }
                index.put(e.getKey(), i);
            }
            start = 1;
        } else {
            for (var e : p.getColumnMap().entrySet()) {
                int n;
                try {
                    n = Integer.parseInt(e.getValue().trim());
                } catch (RuntimeException ex) {
                    n = 0;
                }
                if (n < 1) {
                    throw new ImportParseException("profile has no header row, so the column for " + e.getKey()
                            + " must be a 1-based column number", 0, e.getValue());
                }
                index.put(e.getKey(), n - 1);
            }
        }
        List<Map<CanonicalField, String>> out = new ArrayList<>();
        for (int r = start; r < rows.size(); r++) {
            List<String> cells = rows.get(r);
            Map<CanonicalField, String> m = new EnumMap<>(CanonicalField.class);
            final int fileRow = r + 1;
            index.forEach((field, i) -> {
                String v = i < cells.size() ? cells.get(i) : "";
                if (v.startsWith(ERROR_PREFIX)) {
                    throw new ImportParseException(v.substring(ERROR_PREFIX.length()), fileRow,
                            p.getColumnMap().get(field));
                }
                m.put(field, v);
            });
            out.add(m);
        }
        return out;
    }

    // ---- CSV ----

    private static List<List<String>> readCsv(InputStream in, InputProfile p) {
        String d = p.getDelimiter();
        if (d == null || d.length() != 1) {
            throw new ImportParseException("CSV profile needs a one character delimiter");
        }
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8);
             CSVReader csv = new CSVReaderBuilder(reader)
                     .withCSVParser(new CSVParserBuilder().withSeparator(d.charAt(0))
                             .withEscapeChar(CSVParser.NULL_CHARACTER).build()).build()) {
            List<List<String>> rows = new ArrayList<>();
            String[] line;
            boolean first = true;
            while ((line = csv.readNext()) != null) {
                List<String> cells = new ArrayList<>(line.length);
                for (String c : line) cells.add(c.trim());
                if (first && !cells.isEmpty() && cells.get(0).startsWith("﻿")) {
                    cells.set(0, cells.get(0).substring(1).trim());
                }
                first = false;
                rows.add(cells);
            }
            return rows;
        } catch (IOException | CsvValidationException e) {
            throw new ImportParseException("cannot read CSV file: " + e.getMessage(), 0, null, e);
        }
    }

    // ---- Excel ----

    private static List<List<String>> readExcel(InputStream in, InputProfile p) {
        try (Workbook wb = p.getFormat() == com.openreconcile.profile.ProfileFormat.XLSX
                ? new XSSFWorkbook(new BufferedInputStream(in))
                : new HSSFWorkbook(new BufferedInputStream(in))) {
            if (wb.getNumberOfSheets() == 0) return new ArrayList<>();
            Sheet sheet = wb.getSheetAt(0);
            FormulaEvaluator evaluator = wb.getCreationHelper().createFormulaEvaluator();
            var dateFormat = NumberDateParsing.formatter(p.getDateFormat());
            List<List<String>> rows = new ArrayList<>();
            for (int r = 0; r <= sheet.getLastRowNum(); r++) {
                Row row = sheet.getRow(r);
                List<String> cells = new ArrayList<>();
                if (row != null) {
                    for (int c = 0; c < row.getLastCellNum(); c++) {
                        cells.add(cellText(row.getCell(c), evaluator, dateFormat, r + 1, c + 1));
                    }
                }
                rows.add(cells);
            }
            return rows;
        } catch (IOException | RuntimeException e) {
            if (e instanceof ImportParseException ipe) throw ipe;
            throw new ImportParseException("cannot read " + p.getFormat() + " file: " + e.getMessage(), 0, null, e);
        }
    }

    private static String cellText(Cell cell, FormulaEvaluator evaluator,
                                   java.time.format.DateTimeFormatter dateFormat, int row, int col) {
        if (cell == null) return "";
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            try {
                evaluator.evaluateFormulaCell(cell);
            } catch (RuntimeException e) {
                return ERROR_PREFIX + "cannot evaluate formula '" + cell.getCellFormula() + "': " + e.getMessage();
            }
            type = cell.getCachedFormulaResultType();
        }
        switch (type) {
            case STRING:
                return cell.getStringCellValue().trim();
            case NUMERIC:
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDateTime dt = cell.getLocalDateTimeCellValue();
                    return dt.format(dateFormat).trim();
                }
                return plain(cell.getNumericCellValue());
            case BOOLEAN:
                return String.valueOf(cell.getBooleanCellValue());
            case ERROR:
                return ERROR_PREFIX + "cell contains a spreadsheet error value";
            default:
                return "";
        }
    }

    /** Shortest exact decimal, never exponent notation: 125000.5 stays 125000.5, 5.0 becomes 5. */
    private static String plain(double d) {
        BigDecimal v = BigDecimal.valueOf(d);
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
