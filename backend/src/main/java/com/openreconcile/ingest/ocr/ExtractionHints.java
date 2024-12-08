package com.openreconcile.ingest.ocr;

import java.util.Locale;

/**
 * What the extractor needs to know about the check beyond the OCR result.
 *
 * @param currency the expected currency code, for example {@code INR} or {@code USD}. It decides the order of
 *     day and month in numeric dates that could be read either way
 * @param lowConfidenceThreshold a field below this confidence (0..1) is flagged for review
 */
public record ExtractionHints(String currency, double lowConfidenceThreshold) {
    public ExtractionHints {
        currency = currency == null || currency.isBlank() ? "USD" : currency.trim().toUpperCase(Locale.ROOT);
    }
}
