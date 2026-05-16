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

    /** Parses the model answer. Throws {@link OcrException} when no JSON object can be found at all. */
    public static CheckReadResult parse(String content, ExtractionHints hints) throws OcrException {
        JsonNode root = readObject(content);
        List<String> warnings = new ArrayList<>();
        Map<String, Double> confidence = new LinkedHashMap<>();
        JsonNode confNode = root.path("confidence");
        if (confNode.isObject()) {
            confNode.fields().forEachRemaining(e -> {
                if (e.getValue().isNumber()) {
                    double v = e.getValue().asDouble();
                    if (Double.isFinite(v)) confidence.put(e.getKey(), Math.max(0, Math.min(1, v)));
                }
            });
        }

        String payer = text(root, "payer", MAX_PAYER, warnings);
        BigDecimal amount = amount(root, "amount", warnings);
        LocalDate date = date(root, "date", warnings);
        String chequeNo = chequeNo(root, "chequeNo", warnings);
        String micr = digitsAndSpaces(root, "micr", MAX_MICR, warnings);
        String memo = text(root, "memo", MAX_MEMO, new ArrayList<>());

        Map<String, Double> fieldConf = new LinkedHashMap<>();
        Set<String> low = new LinkedHashSet<>();
        double threshold = hints.lowConfidenceThreshold();
        Object[] values = {payer, amount, date, chequeNo, micr};
        String[] names = {"payer", "amount", "date", "chequeNo", "micr"};
        for (int i = 0; i < names.length; i++) {
            String name = names[i];
            if (values[i] == null) {
                low.add(name);
                continue;
            }
            Double c = confidence.get(name);
            if (c == null) {
                c = MISSING_CONFIDENCE;
                warnings.add("the AI answer gave no confidence for " + name + ", treated as low");
            }
            fieldConf.put(name, c);
            if (c < threshold) low.add(name);
        }

        JsonNode warnNode = root.path("warnings");
        if (warnNode.isArray()) {
            for (JsonNode w : warnNode) {
                if (w.isTextual() && !w.asText().isBlank()) {
                    String clean = cap(w.asText().trim().replaceAll("[\\r\\n]+", " "), 300);
                    if (!warnings.contains(clean)) warnings.add(clean);
                    if (warnings.size() >= MAX_WARNINGS) break;
                }
            }
        }
        return new CheckReadResult(new CheckFields(payer, amount, date, chequeNo, micr, fieldConf, low, warnings), memo);
    }

    private static JsonNode readObject(String content) throws OcrException {
        if (content == null) throw new OcrException("AI OCR returned an empty answer");
        String text = content.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) throw new OcrException("AI OCR returned an answer that is not a JSON object");
        try {
            JsonNode node = JSON.readTree(text.substring(start, end + 1));
            if (node == null || !node.isObject()) throw new OcrException("AI OCR returned an answer that is not a JSON object");
            return node;
        } catch (JsonProcessingException e) {
            throw new OcrException("AI OCR returned an answer that is not valid JSON", false, e);
        }
    }

    private static String text(JsonNode root, String field, int max, List<String> warnings) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull()) return null;
        if (!n.isTextual()) {
            warnings.add("the AI answer gave " + field + " with an unexpected type, ignored");
            return null;
        }
        String v = n.asText().trim().replaceAll("\\s+", " ");
        return v.isEmpty() ? null : cap(v, max);
    }

    private static String digitsAndSpaces(JsonNode root, String field, int max, List<String> warnings) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull()) return null;
        if (!n.isTextual()) {
            warnings.add("the AI answer gave " + field + " with an unexpected type, ignored");
            return null;
        }
        String v = n.asText().trim().replaceAll("\\s+", " ");
        if (v.isEmpty()) return null;
        if (!v.matches("[0-9 ()+\\-.]{6,}")) {
            warnings.add("the AI answer gave " + field + " that does not look like a MICR line, ignored");
            return null;
        }
        return cap(v, max);
    }

    private static String chequeNo(JsonNode root, String field, List<String> warnings) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull()) return null;
        String v;
        if (n.isTextual()) v = n.asText().trim();
        else if (n.isIntegralNumber()) v = n.asText();
        else {
            warnings.add("the AI answer gave " + field + " with an unexpected type, ignored");
            return null;
        }
        if (v.isEmpty()) return null;
        if (!v.matches("\\d{1,20}")) {
            warnings.add("the AI answer gave " + field + " that is not a check number, ignored");
            return null;
        }
        return cap(v, MAX_CHEQUE);
    }

    private static BigDecimal amount(JsonNode root, String field, List<String> warnings) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull()) return null;
        if (!n.isTextual() && !n.isNumber()) {
            warnings.add("the AI answer gave " + field + " with an unexpected type, ignored");
            return null;
        }
        String raw = n.asText().trim()
                .replaceFirst("(?i)^(US\\$|USD|INR|Rs\\.?|₹|\\$)\\s*", "")
                .replace(" ", "");
        if (raw.isEmpty()) return null;
        BigDecimal v;
        try {
            v = NumberDateParsing.parseAmount(raw);
        } catch (RuntimeException e) {
            warnings.add("the AI answer gave " + field + " that is not a valid number, ignored");
            return null;
        }
        if (v.signum() <= 0) {
            warnings.add("the AI answer gave a non-positive " + field + ", ignored");
            return null;
        }
        if (v.stripTrailingZeros().scale() > 4) {
            v = v.setScale(4, RoundingMode.HALF_UP);
        }
        if (v.precision() - v.scale() > MAX_AMOUNT_INTEGER_DIGITS) {
            warnings.add("the AI answer gave an " + field + " that is too large, ignored");
            return null;
        }
        return v;
    }

    private static LocalDate date(JsonNode root, String field, List<String> warnings) {
        JsonNode n = root.get(field);
        if (n == null || n.isNull()) return null;
        if (!n.isTextual()) {
            warnings.add("the AI answer gave " + field + " with an unexpected type, ignored");
            return null;
        }
        String v = n.asText().trim();
        if (v.isEmpty()) return null;
        try {
            return LocalDate.parse(v);
        } catch (DateTimeException e) {
            warnings.add("the AI answer gave a " + field + " that is not yyyy-MM-dd, ignored");
            return null;
        }
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
