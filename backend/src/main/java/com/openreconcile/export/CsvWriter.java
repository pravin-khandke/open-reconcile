package com.openreconcile.export;

import com.openreconcile.profile.ColumnSpec;
import com.openreconcile.profile.ExportField;
import com.openreconcile.profile.OutputProfile;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes rows as CSV following RFC 4180 with the profile's delimiter, header, date format, decimal separator and
 * encoding. Lines end with CRLF (the RFC; every ERP importer reads it), also after the last row.
 *
 * <p>A value is quoted when it contains the delimiter, a double quote, CR or LF, and quotes inside are doubled.
 * Text cells are protected against formula injection with a leading single quote (see {@link Cells#safeText}),
 * numbers and dates are not.
 *
 * <p><b>Encoding policy.</b> A character the encoding cannot represent (a Devanagari name in ISO-8859-1) fails
 * the whole export with a message that names the first payment, so the ERP never receives silently replaced
 * names. UTF-8 and UTF-16LE represent everything. An optional BOM is written first for those two.
 */
final class CsvWriter {
    private CsvWriter() {}

    static void write(OutputProfile p, List<ExportRow> rows, OutputStream out) throws IOException {
        Charset charset = Charset.forName(p.getEncoding());
        CharsetEncoder check = charset.newEncoder();
        if (p.isUtf8Bom()) {
            if (charset.equals(StandardCharsets.UTF_8)) out.write(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            else if (charset.equals(StandardCharsets.UTF_16LE)) out.write(new byte[] {(byte) 0xFF, (byte) 0xFE});
        }
        char delimiter = p.getDelimiter().charAt(0);
        List<ColumnSpec> cols = p.getColumns();
        DateTimeFormatter dates = DateTimeFormatter.ofPattern(p.getDateFormat(), java.util.Locale.ROOT);
        char decimal = p.getDecimalSeparator().charAt(0);
        BufferedWriter w = new BufferedWriter(new OutputStreamWriter(out, charset), 1 << 16);
        if (p.isHeader()) {
            List<String> cells = new ArrayList<>();
            for (ColumnSpec c : cols) cells.add(Cells.safeText(c.label()));
            writeLine(w, cells, delimiter, check, charset, "a column label");
        }
        ExportField[] fields = cols.stream().map(ColumnSpec::exportField).toArray(ExportField[]::new);
        for (ExportRow r : rows) {
            List<String> cells = new ArrayList<>(fields.length);
            for (ExportField f : fields) cells.add(cell(f, r.value(f), dates, decimal));
            writeLine(w, cells, delimiter, check, charset, "payment " + r.paymentId());
        }
        w.flush();
    }

    private static String cell(ExportField f, Object v, DateTimeFormatter dates, char decimal) {
        if (v == null) return "";
        if (v instanceof LocalDate d) return dates.format(d);
        if (v instanceof BigDecimal b) {
            String s = Cells.plain(b);
            return decimal == '.' ? s : s.replace('.', decimal);
        }
        return Cells.safeText((String) v);
    }

    private static void writeLine(BufferedWriter w, List<String> cells, char delimiter, CharsetEncoder check,
                                  Charset charset, String where) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            String s = cells.get(i);
            if (!check.canEncode(s)) {
                boolean unicode = charset.equals(StandardCharsets.UTF_8) || charset.equals(StandardCharsets.UTF_16LE);
                throw ExportException.unprocessable("UNREPRESENTABLE_CHARACTER", unicode
                        ? where + " has an invalid character (for example an unpaired surrogate) that " + charset.name()
                                + " cannot encode. Correct the value."
                        : where + " has a character that " + charset.name() + " cannot represent, so the file would be corrupted."
                                + " Use a profile with encoding UTF-8 or correct the value.");
            }
            if (i > 0) w.write(delimiter);
            w.write(quote(s, delimiter));
        }
        w.write("\r\n");
    }

    private static String quote(String s, char delimiter) {
        boolean need = false;
        for (int i = 0; i < s.length() && !need; i++) {
            char c = s.charAt(i);
            need = c == delimiter || c == '"' || c == '\r' || c == '\n';
        }
        return need ? "\"" + s.replace("\"", "\"\"") + "\"" : s;
    }
}
