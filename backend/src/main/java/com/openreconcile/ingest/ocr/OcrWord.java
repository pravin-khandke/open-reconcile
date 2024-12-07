package com.openreconcile.ingest.ocr;

/** One word the OCR engine found. {@code confidence} is 0..1. The box is in pixels, origin top left. */
public record OcrWord(String text, double confidence, int x, int y, int w, int h) {
    public OcrWord {
        text = text == null ? "" : text;
        confidence = Math.max(0.0, Math.min(1.0, confidence));
    }
}
