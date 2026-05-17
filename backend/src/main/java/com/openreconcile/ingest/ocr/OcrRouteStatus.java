package com.openreconcile.ingest.ocr;

/**
 * What the admin OCR status shows: which route is selected, whether the local engine is usable and
 * whether the AI route has its key and model. No key or secret is included.
 */
public record OcrRouteStatus(String selectedEngine,
                             boolean tesseractAvailable,
                             String tesseractReason,
                             boolean aiConfigured,
                             String aiReason,
                             String aiModel) {}
