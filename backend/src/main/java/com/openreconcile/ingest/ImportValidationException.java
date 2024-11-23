package com.openreconcile.ingest;

/** A record in an import file is not acceptable. The whole file fails and nothing is saved. */
public class ImportValidationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ImportValidationException(String message) {
        super(message);
    }
}
