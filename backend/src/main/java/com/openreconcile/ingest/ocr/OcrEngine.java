package com.openreconcile.ingest.ocr;

import java.util.Locale;

/**
 * The OCR routes an operator can choose with the {@code OCR_ENGINE} setting.
 *
 * <p>{@link #TESSERACT} runs on the server with the built-in Tesseract 5 engine and has no per page
 * service cost. {@link #AI} sends the page image to the vision model configured for Spring AI and
 * costs per request at the chosen provider. Both routes produce the same {@link CheckFields} and go
 * through the same human review; neither can approve a payment.
 */
public enum OcrEngine {
    TESSERACT,
    AI;

    /** Parses a setting value, returning null when it is not a known route. */
    public static OcrEngine parse(String value) {
        if (value == null) return null;
        try {
            return valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
