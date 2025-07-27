package com.openreconcile.profile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The editable content of an output profile as received (all text). Validation of the rules is {@link OutputProfileService#validate}. */
public record OutputProfileSpec(String name, String format, String delimiter, Boolean header, String dateFormat, String encoding,
                                Boolean utf8Bom, String decimalSeparator, List<Column> columns) {
    public record Column(String field, String label) {}

    /** Field level errors: the shape first, then the service rules. */
    public Map<String, String> validate(OutputProfileService service) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (InputProfileSpec.parse(ProfileFormat.class, format) == null) {
            errors.put("format", "format must be one of CSV, XLS, XLSX");
        }
        if (header == null) errors.put("header", "header is required (true or false)");
        if (columns != null && columns.stream().anyMatch(c -> c == null)) errors.put("columns", "a column entry is empty");
        if (!errors.isEmpty()) return errors;
        try {
            service.validate(toEntity());
        } catch (IllegalArgumentException e) {
            String m = e.getMessage();
            String prefix = "invalid output profile: ";
            for (String part : (m.startsWith(prefix) ? m.substring(prefix.length()) : m).split("; ")) {
                errors.merge(keyOf(part), part, (a, b) -> a + "; " + b);
            }
        }
        return errors;
    }

    private static String keyOf(String message) {
        if (message.startsWith("column ")) return "columns";
        if (message.startsWith("name")) return "name";
        if (message.startsWith("format")) return "format";
        if (message.startsWith("delimiter")) return "delimiter";
        if (message.startsWith("encoding")) return "encoding";
        if (message.startsWith("bom")) return "utf8Bom";
        if (message.startsWith("decimal")) return "decimalSeparator";
        if (message.startsWith("date format")) return "dateFormat";
        if (message.startsWith("columns")) return "columns";
        return "profile";
    }

    /** An entity with defaults filled in. CSV only settings are cleared for XLS and XLSX. Call after the shape checks. */
    public OutputProfile toEntity() {
        ProfileFormat f = ProfileFormat.valueOf(format);
        boolean csv = f == ProfileFormat.CSV;
        List<ColumnSpec> cols = new ArrayList<>();
        if (columns != null) for (Column c : columns) cols.add(new ColumnSpec(c.field(), c.label() == null ? null : c.label().strip()));
        OutputProfile p = new OutputProfile(name == null ? null : name.strip(), f, csv ? delimiter : null, Boolean.TRUE.equals(header),
                dateFormat, csv ? (encoding == null ? "UTF-8" : encoding) : "UTF-8", cols);
        p.setUtf8Bom(csv && Boolean.TRUE.equals(utf8Bom));
        p.setDecimalSeparator(decimalSeparator == null ? "." : decimalSeparator);
        return p;
    }

    public void applyTo(OutputProfile target) {
        OutputProfile n = toEntity();
        target.setName(n.getName());
        target.setFormat(n.getFormat());
        target.setDelimiter(n.getDelimiter());
        target.setHeader(n.isHeader());
        target.setDateFormat(n.getDateFormat());
        target.setEncoding(n.getEncoding());
        target.setUtf8Bom(n.isUtf8Bom());
        target.setDecimalSeparator(n.getDecimalSeparator());
        target.setColumns(n.getColumns());
    }

    public static OutputProfileSpec of(OutputProfile p) {
        List<Column> cols = new ArrayList<>();
        for (ColumnSpec c : p.getColumns()) cols.add(new Column(c.field(), c.label()));
        return new OutputProfileSpec(p.getName(), p.getFormat().name(), p.getDelimiter(), p.isHeader(), p.getDateFormat(), p.getEncoding(),
                p.isUtf8Bom(), p.getDecimalSeparator(), cols);
    }
}
