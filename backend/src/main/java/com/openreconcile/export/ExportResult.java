package com.openreconcile.export;

import java.nio.file.Path;

/**
 * What an export wrote. When there was nothing to export, {@code file} and {@code batchId} are null, the counts are
 * zero and {@code message} says why: no empty file and no batch are created.
 */
public record ExportResult(Path file, Long batchId, int rows, int payments, String message) {
    public static ExportResult empty(String message) {
        return new ExportResult(null, null, 0, 0, message);
    }

    public boolean isEmpty() {
        return file == null;
    }

    /** The file name only: callers must never show the server path. */
    public String fileName() {
        return file == null ? null : file.getFileName().toString();
    }
}
