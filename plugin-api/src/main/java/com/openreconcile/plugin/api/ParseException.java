package com.openreconcile.plugin.api;

/** The file could not be read. Carries the 1-based row or line number when the plugin knows it, else 0. */
public class ParseException extends Exception {
    private static final long serialVersionUID = 1L;

    private final int row;

    public ParseException(String message) {
        this(message, 0, null);
    }

    public ParseException(String message, int row) {
        this(message, row, null);
    }

    public ParseException(String message, int row, Throwable cause) {
        super(message, cause);
        this.row = Math.max(row, 0);
    }

    /** Row or line number in the file, or 0 when unknown. */
    public int getRow() {
        return row;
    }
}
