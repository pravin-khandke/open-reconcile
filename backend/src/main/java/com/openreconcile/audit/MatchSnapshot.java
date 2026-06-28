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

    public static MatchSnapshot fromJson(long historyId, JsonNode root) {
        List<SnapshotPayment> payments = new ArrayList<>();
        for (JsonNode p : root.path("payments")) payments.add(SnapshotPayment.from(p));
        List<SnapshotInvoice> invoices = new ArrayList<>();
        for (JsonNode i : root.path("invoices")) invoices.add(SnapshotInvoice.from(i));
        List<SnapshotAllocation> allocations = new ArrayList<>();
        for (JsonNode a : root.path("allocations")) allocations.add(SnapshotAllocation.from(a));
        SnapshotSettings settings = settings(root.path("settings"));
        Instant occurredAt = null;
        String at = text(root, "occurredAt");
        if (at != null) {
            try {
                occurredAt = Instant.parse(at);
            } catch (RuntimeException ignored) {
                occurredAt = null;
            }
        }
        return new MatchSnapshot(historyId, proposalId(root), text(root, "event"), text(root, "matchCase"),
                decimal(root, "confidence"), decimal(root, "difference"),
                root.path("warning").asBoolean(false), root.path("edited").asBoolean(false),
                root.path("contested").asBoolean(false), text(root, "evidence"), payments, invoices, allocations,
                root.path("extras"), settings, text(root, "actor"), text(root, "source"), occurredAt);
    }

    public boolean isApproved() {
        return "APPROVED".equals(event) || "EXPORTED".equals(event);
    }

    public Optional<SnapshotPayment> payment(long id) {
        return payments.stream().filter(p -> p.id() == id).findFirst();
    }

    public Optional<SnapshotInvoice> invoice(long id) {
        return invoices.stream().filter(i -> i.id() == id).findFirst();
    }

    public boolean confirmedOverpayment() {
        return extras.path("confirmedOverpayment").asBoolean(false);
    }

    public boolean confirmedUnderpayment() {
        return extras.path("confirmedUnderpayment").asBoolean(false);
    }

    public boolean acknowledgedLowConfidence() {
        return extras.path("acknowledgedLowConfidence").asBoolean(false);
    }

    public Map<String, Object> extrasMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        extras.fields().forEachRemaining(e -> out.put(e.getKey(), JSON.convertValue(e.getValue(), Object.class)));
        return out;
    }

    private static Long proposalId(JsonNode root) {
        JsonNode n = root.get("proposalId");
        return n == null || n.isNull() ? null : n.asLong();
    }

    private static SnapshotSettings settings(JsonNode n) {
        if (n == null || !n.isObject()) return SnapshotSettings.defaults();
        return new SnapshotSettings(decimal(n, "amountTolerance"),
                n.path("dateWindowDays").asInt(30), n.path("maxSplitInvoices").asInt(6),
                decimal(n, "confidenceLow"), decimal(n, "confidenceHigh"), decimal(n, "ocrLowConfidence"));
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

    /** Serializes an extras map to a JSON object node, dropping null values. Used by the recorder. */
    public static ObjectNode toExtrasNode(Map<String, Object> extras) {
        ObjectNode node = JSON.createObjectNode();
        if (extras == null) return node;
        for (Map.Entry<String, Object> e : extras.entrySet()) {
            if (e.getValue() == null) continue;
            node.set(e.getKey(), JSON.valueToTree(e.getValue()));
        }
        return node;
    }
}
