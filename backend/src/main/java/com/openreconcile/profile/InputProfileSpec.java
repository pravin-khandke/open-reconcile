package com.openreconcile.profile;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The editable content of an input profile as it arrives from the admin API or a profile file (all text, nothing
 * trusted yet). {@link #validate()} returns field level errors. The model has no charset, number format or skip rows
 * setting because the tabular parser reads UTF-8 and ignores them, so none is accepted here.
 */
public record InputProfileSpec(String name, String kind, String format, String delimiter, Boolean hasHeader,
                               String dateFormat, Map<String, String> columnMap) {
    public static final Set<String> DELIMITERS = Set.of(",", ";", "\t", "|");
    public static final int MAX_COLUMNS = 20;
    public static final int MAX_COLUMN_NUMBER = 1000;
    private static final Pattern DATE_PATTERN = Pattern.compile("[yMd\\-/. ,]{1,64}");

    public Map<String, String> validate() {
        Map<String, String> errors = new LinkedHashMap<>();
        if (name == null || name.isBlank()) errors.put("name", "name is required");
        else if (name.strip().length() > 128) errors.put("name", "name must be at most 128 characters");
        else if (hasControl(name)) errors.put("name", "name must not contain control characters");
        else if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.strip().equals(".") || name.strip().equals("..")) {
            errors.put("name", "name must not contain / or \\ (the name is also an inbound folder name)");
        }
        ProfileKind k = parse(ProfileKind.class, kind);
        if (k == null) errors.put("kind", "kind must be one of CUSTOMERS, INVOICES, BANK_STATEMENT");
        ProfileFormat f = parse(ProfileFormat.class, format);
        if (f == null) errors.put("format", "format must be one of CSV, XLS, XLSX");
        if (f == ProfileFormat.CSV && (delimiter == null || !DELIMITERS.contains(delimiter))) {
            errors.put("delimiter", "delimiter must be one of comma, semicolon, tab or pipe");
        }
        if (hasHeader == null) errors.put("hasHeader", "hasHeader is required (true or false)");
        validateDate(errors);
        validateColumns(errors, k);
        return errors;
    }

    private void validateDate(Map<String, String> errors) {
        String msg = "dateFormat must be a pattern of y, M and d with separators - . / space comma, such as dd/MM/yyyy";
        if (dateFormat == null || !DATE_PATTERN.matcher(dateFormat).matches()) {
            errors.put("dateFormat", msg);
            return;
        }
        try {
            // the same strict formatter the parser builds (y is read as u), Locale.ROOT; the text must read back to the same date
            DateTimeFormatter fmt = DateTimeFormatter.ofPattern(dateFormat.replace('y', 'u'), Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
            LocalDate d = LocalDate.of(2025, 1, 5);
            if (!LocalDate.parse(fmt.format(d), fmt).equals(d)) errors.put("dateFormat", msg + " and contain year, month and day");
        } catch (IllegalArgumentException | java.time.DateTimeException e) {
            errors.put("dateFormat", msg + " and contain year, month and day");
        }
    }

    private void validateColumns(Map<String, String> errors, ProfileKind k) {
        if (columnMap == null || columnMap.isEmpty()) {
            errors.put("columnMap", "columnMap must map at least one column");
            return;
        }
        if (columnMap.size() > MAX_COLUMNS) errors.put("columnMap", "columnMap has at most " + MAX_COLUMNS + " entries");
        Map<CanonicalField, String> known = new EnumMap<>(CanonicalField.class);
        for (Map.Entry<String, String> e : columnMap.entrySet()) {
            String key = "columnMap." + e.getKey();
            CanonicalField field = parse(CanonicalField.class, e.getKey());
            if (field == null) {
                errors.put(key.length() > 60 ? "columnMap" : key, "unknown target field '" + shorten(e.getKey()) + "'");
                continue;
            }
            known.put(field, e.getValue());
            String v = e.getValue();
            if (v == null || v.isBlank()) errors.put(key, "column reference must not be empty");
            else if (v.strip().length() > 128) errors.put(key, "column reference must be at most 128 characters");
            else if (hasControl(v)) errors.put(key, "column reference must not contain control characters");
            else if (Boolean.FALSE.equals(hasHeader) && !numberOk(v.strip())) {
                errors.put(key, "without a header row the column reference must be a column number from 1 to " + MAX_COLUMN_NUMBER);
            }
        }
        if (k != null) {
            for (CanonicalField r : required(k)) {
                if (!known.containsKey(r)) errors.putIfAbsent("columnMap." + r, "a " + k + " profile must map " + r);
            }
        }
    }

    static java.util.List<CanonicalField> required(ProfileKind k) {
        return switch (k) {
            case BANK_STATEMENT -> java.util.List.of(CanonicalField.AMOUNT, CanonicalField.DATE);
            case INVOICES -> java.util.List.of(CanonicalField.INVOICE_NO, CanonicalField.CUSTOMER_REF, CanonicalField.AMOUNT, CanonicalField.DATE);
            case CUSTOMERS -> java.util.List.of(CanonicalField.CUSTOMER_REF, CanonicalField.CUSTOMER_NAME);
        };
    }

    private static boolean numberOk(String v) {
        if (v.length() > 4 || !v.chars().allMatch(c -> c >= '0' && c <= '9')) return false;
        int n = Integer.parseInt(v);
        return n >= 1 && n <= MAX_COLUMN_NUMBER;
    }

    /** A new entity from a spec that passed {@link #validate()}. */
    public InputProfile toEntity() {
        InputProfile p = new InputProfile(name.strip(), ProfileKind.valueOf(kind), ProfileFormat.valueOf(format), null,
                hasHeader, dateFormat, Map.of());
        applyTo(p);
        return p;
    }

    /** Copies the (validated) values onto an entity. A delimiter is only kept for CSV. */
    public void applyTo(InputProfile p) {
        p.setName(name.strip());
        p.setKind(ProfileKind.valueOf(kind));
        p.setFormat(ProfileFormat.valueOf(format));
        p.setDelimiter(ProfileFormat.valueOf(format) == ProfileFormat.CSV ? delimiter : null);
        p.setHasHeader(hasHeader);
        p.setDateFormat(dateFormat);
        Map<CanonicalField, String> m = new EnumMap<>(CanonicalField.class);
        columnMap.forEach((k, v) -> m.put(CanonicalField.valueOf(k), v.strip()));
        p.setColumnMap(m);
    }

    public static InputProfileSpec of(InputProfile p) {
        Map<String, String> m = new LinkedHashMap<>();
        new EnumMap<>(p.getColumnMap()).forEach((k, v) -> m.put(k.name(), v));
        return new InputProfileSpec(p.getName(), p.getKind().name(), p.getFormat().name(), p.getDelimiter(), p.isHasHeader(), p.getDateFormat(), m);
    }

    static <E extends Enum<E>> E parse(Class<E> type, String raw) {
        if (raw == null) return null;
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static boolean hasControl(String s) {
        return s.chars().anyMatch(c -> c < 0x20 || c == 0x7F);
    }

    private static String shorten(String s) {
        String t = s.length() > 40 ? s.substring(0, 40) + "..." : s;
        return hasControl(t) ? "?" : t;
    }
}
