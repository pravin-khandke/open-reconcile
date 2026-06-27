package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A typed view of one {@code match_history.payload}. The JSON stays the source of truth in the database;
 * this record is what the audit rules and the AI audit read. Unknown fields are ignored so older and
 * newer snapshots stay readable.
 */
public record MatchSnapshot(long historyId,
                            Long proposalId,
                            String event,
                            String matchCase,
                            BigDecimal confidence,
                            BigDecimal difference,
                            boolean warning,
                            boolean edited,
                            boolean contested,
                            String evidence,
                            List<SnapshotPayment> payments,
                            List<SnapshotInvoice> invoices,
                            List<SnapshotAllocation> allocations,
                            JsonNode extras,
                            SnapshotSettings settings,
                            String actor,
                            String source,
                            Instant occurredAt) {
    private static final ObjectMapper JSON = new ObjectMapper();

    public MatchSnapshot {
        payments = payments == null ? List.of() : List.copyOf(payments);
        invoices = invoices == null ? List.of() : List.copyOf(invoices);
        allocations = allocations == null ? List.of() : List.copyOf(allocations);
        extras = extras == null || !extras.isObject() ? JsonNodeFactory.instance.objectNode() : extras;
        settings = settings == null ? SnapshotSettings.defaults() : settings;
    }

    /** Parses a stored payload. Returns empty when the text is not a JSON object. */
    public static Optional<MatchSnapshot> fromPayload(long historyId, String payloadJson) {
        if (payloadJson == null || payloadJson.isBlank()) return Optional.empty();
        try {
            JsonNode root = JSON.readTree(payloadJson);
            if (root == null || !root.isObject()) return Optional.empty();
            return Optional.of(fromJson(historyId, root));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
