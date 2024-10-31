package com.openreconcile.ingest;

/** A file or cell could not be read. Names the row (1-based, file row) and column when known. */
public class ImportParseException extends RuntimeException {
    private final int row;
    private final String column;

    public ImportParseException(String message) {
        this(message, 0, null, null);
    }

    public ImportParseException(String message, int row, String column) {
        this(message, row, column, null);
    }

    public ImportParseException(String message, int row, String column, Throwable cause) {
        super(describe(message, row, column), cause);
        this.row = row;
        this.column = column;
    }

    private static String describe(String message, int row, String column) {
        StringBuilder sb = new StringBuilder();
        if (row > 0) sb.append("Row ").append(row);
        if (column != null) sb.append(row > 0 ? ", column '" : "Column '").append(column).append('\'');
        if (sb.length() > 0) sb.append(": ");
        return sb.append(message).toString();
    }

    /** File row number, 0 when unknown. */
    public int getRow() { return row; }

    public String getColumn() { return column; }
}
