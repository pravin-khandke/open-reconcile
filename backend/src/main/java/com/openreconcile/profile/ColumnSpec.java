package com.openreconcile.profile;

/**
 * One output column: the {@link ExportField} it carries (by name, so a stored profile with an unknown name
 * still loads and is refused by validation) and the label written in the header.
 */
public record ColumnSpec(String field, String label) {
    /** The field, or an IllegalArgumentException naming an unknown field. Never a silent blank column. */
    public ExportField exportField() {
        try {
            return ExportField.valueOf(field == null ? "" : field);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown export field '" + field + "'");
        }
    }
}
