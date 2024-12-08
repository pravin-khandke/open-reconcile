package com.openreconcile.ingest.ocr;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The fields read from one check. A field that was not found is null and absent from
 * {@code fieldConfidence}, and it is listed in {@code lowConfidenceFields} as flagged missing. A field found
 * with a confidence under the threshold, or with a problem such as a bad routing checksum or two competing
 * values, is in {@code lowConfidenceFields} too. Field names are {@code payer}, {@code amount}, {@code date},
 * {@code chequeNo} and {@code micr}. {@code warnings} explain every flag in plain words.
 */
public record CheckFields(
        String payer,
        BigDecimal amount,
        LocalDate date,
        String chequeNo,
        String micr,
        Map<String, Double> fieldConfidence,
        Set<String> lowConfidenceFields,
        List<String> warnings) {

    public CheckFields {
        fieldConfidence = fieldConfidence == null ? Map.of() : Map.copyOf(fieldConfidence);
        lowConfidenceFields = lowConfidenceFields == null ? Set.of() : Set.copyOf(lowConfidenceFields);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    /** True when the field was not found at all (as opposed to found with low confidence). */
    public boolean isMissing(String field) {
        return !fieldConfidence.containsKey(field);
    }
}
