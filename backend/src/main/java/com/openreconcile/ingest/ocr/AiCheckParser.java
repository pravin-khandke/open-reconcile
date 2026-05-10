package com.openreconcile.ingest.ocr;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ingest.NumberDateParsing;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the JSON answer of the AI OCR route into {@link CheckFields}. The parser is deliberately strict
 * and forgiving in the same way as {@link CheckExtractor}: a field with a wrong type, an impossible date
 * or a non-positive amount becomes missing and flagged, never a guessed value. Confidence values are
 * clamped to 0..1; a present field without a confidence gets 0.5 and a warning so the reviewer sees it.
 * The answer is untrusted text: markdown fences are removed, anything after the JSON object is ignored
 * and oversized values are cut to the same limits as the local route.
 */
public final class AiCheckParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> FIELDS = Set.of("payer", "amount", "date", "chequeNo", "micr");
    private static final double MISSING_CONFIDENCE = 0.5;
    private static final int MAX_PAYER = 255;
    private static final int MAX_CHEQUE = 32;
    private static final int MAX_MICR = 100;
    private static final int MAX_MEMO = 1000;
    private static final int MAX_WARNINGS = 20;
    private static final int MAX_AMOUNT_INTEGER_DIGITS = 12;

    private AiCheckParser() {}
}
