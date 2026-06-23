package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;

/** One invoice as it was when the match history row was written. */
public record SnapshotInvoice(long id,
                              long customerId,
                              String customerExternalRef,
                              String customerName,
                              String number,
                              BigDecimal amount,
                              String currency,
                              LocalDate issueDate,
                              LocalDate dueDate,
                              BigDecimal remaining) {

    static SnapshotInvoice from(JsonNode n) {
        return new SnapshotInvoice(n.path("id").asLong(), n.path("customerId").asLong(),
                text(n, "customerExternalRef"), text(n, "customerName"), text(n, "number"),
                decimal(n, "amount"), text(n, "currency"), date(n, "issueDate"), date(n, "dueDate"),
                decimal(n, "remaining"));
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
