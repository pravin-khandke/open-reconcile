package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;

/** One payment-to-invoice allocation in a match history snapshot. */
public record SnapshotAllocation(long paymentId, long invoiceId, BigDecimal amount, String status) {
    static SnapshotAllocation from(JsonNode n) {
        return new SnapshotAllocation(n.path("paymentId").asLong(), n.path("invoiceId").asLong(),
                decimal(n.path("amount")), text(n.path("status")));
    }

    private static BigDecimal decimal(JsonNode n) {
        if (n == null || n.isNull()) return null;
        try {
            return new BigDecimal(n.asText());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.asText();
    }
}
