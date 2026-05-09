package com.openreconcile.ingest.ocr;

import java.awt.image.BufferedImage;

/** One OCR route that can read a check page into {@link CheckFields}. */
public interface CheckOcrEngine {
    /** Stable name stored in the payment attributes, for example {@code TESSERACT} or {@code AI}. */
    String id();

    /** Null when the route is ready, otherwise a short reason safe to show to an admin. */
    String unavailableReason();

    /** Reads one page. Throws {@link OcrException} when the page cannot be read; never returns guessed fields. */
    CheckReadResult read(BufferedImage image, ExtractionHints hints) throws OcrException;
}
