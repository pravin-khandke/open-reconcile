package com.openreconcile.ingest.ocr;

/** The OCR engine could not read an image. The message is safe to show to a user. */
public class OcrException extends Exception {
    private static final long serialVersionUID = 1L;

    private final boolean timeout;

    public OcrException(String message) {
        this(message, false, null);
    }

    public OcrException(String message, boolean timeout, Throwable cause) {
        super(message, cause);
        this.timeout = timeout;
    }

    /** True when the engine ran out of time on the page. The page counts as unreadable. */
    public boolean isTimeout() {
        return timeout;
    }
}
