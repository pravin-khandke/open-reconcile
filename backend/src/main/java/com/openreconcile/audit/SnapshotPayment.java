package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.Set;

/** One payment as it was when the match history row was written. */
public record SnapshotPayment(long id,
                              String source,
                              BigDecimal amount,
                              String currency,
                              LocalDate date,
                              String reference,
                              String utr,
                              String chequeNo,
                              String payer,
                              String narration,
                              String status,
                              boolean returnEntry,
                              boolean proposable,
                              boolean needsManualEntry,
                              Set<String> lowOcrFields,
                              String approvedBy) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public SnapshotPayment {
        lowOcrFields = lowOcrFields == null ? Set.of() : Set.copyOf(lowOcrFields);
    }

    static SnapshotPayment from(JsonNode n) {
        Set<String> low = new LinkedHashSet<>();
        JsonNode ocr = n.path("ocrConfidence");
        if (ocr.isTextual()) {
            try {
                ocr = JSON.readTree(ocr.asText());
            } catch (Exception e) {
                ocr = null;
            }
        }
        if (ocr != null && ocr.isObject()) {
            for (JsonNode f : ocr.path("low")) {
                if (f.isTextual() && !f.asText().isBlank()) low.add(f.asText());
            }
        }
        for (JsonNode f : n.path("lowOcrFields")) {
            if (f.isTextual() && !f.asText().isBlank()) low.add(f.asText());
        }
        return new SnapshotPayment(n.path("id").asLong(),
                text(n, "source"), decimal(n, "amount"), text(n, "currency"), date(n, "date"),
                text(n, "reference"), text(n, "utr"), text(n, "chequeNo"), text(n, "payer"), text(n, "narration"),
                text(n, "status"), n.path("returnEntry").asBoolean(false), n.path("proposable").asBoolean(true),
                n.path("needsManualEntry").asBoolean(false), low, text(n, "approvedBy"));
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    private static BigDecimal decimal(JsonNode n, String field) {
        String t = text(n, field);
        if (t == null || t.isBlank()) return null;
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static LocalDate date(JsonNode n, String field) {
        String t = text(n, field);
        if (t == null || t.isBlank()) return null;
        try {
            return LocalDate.parse(t);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
