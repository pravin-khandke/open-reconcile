package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Writes immutable rows to {@code match_history}. Every proposal and every decision on a match calls
 * this recorder in the same transaction as the change, so the history contains exactly what the matching
 * job and reviewers did, including proposals that were later refreshed, unlinked or marked unmatched.
 *
 * <p>A row stores a self-contained snapshot (payments, invoices including customer names and remaining,
 * allocations, evidence, settings and any extra facts of the event) as JSONB, plus columns for filtering.
 * Lookup tables {@code match_history_payment} and {@code match_history_invoice} point from history rows
 * to payment and invoice ids. The history is append only: nothing updates or deletes a row.
 */
@Component
public class MatchHistoryRecorder {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final JdbcTemplate jdbc;
    private final SettingsService settings;

    public MatchHistoryRecorder(JdbcTemplate jdbc, SettingsService settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    /**
     * Records the current state of a proposal. Call before deleting a proposal (expired, unlinked,
     * unmatched) or after the change (proposed, linked, approved, reopened).
     *
     * @return the new history row id
     */
    public long record(long proposalId, MatchEvent event, String actor, String source, Map<String, Object> extras) {
        List<Map<String, Object>> proposals = jdbc.query("SELECT id, match_case, difference, confidence, warning, edited,"
                        + " contested, evidence, confirmed_at, confirmed_by FROM proposal WHERE id = ?",
                (rs, n) -> proposalMap(rs), proposalId);
        if (proposals.isEmpty()) return -1;
        Map<String, Object> proposal = proposals.get(0);
        List<Map<String, Object>> payments = jdbc.query("SELECT p.id, p.source, p.amount, p.currency, p.date, p.reference,"
                        + " p.utr, p.cheque_no, p.payer, p.narration, p.status, p.return_entry, p.proposable,"
                        + " p.needs_manual_entry, p.ocr_confidence::text AS ocr_confidence, p.approved_by"
                        + " FROM proposal_payment pp JOIN payment p ON p.id = pp.payment_id"
                        + " WHERE pp.proposal_id = ? ORDER BY p.id", (rs, n) -> paymentMap(rs), proposalId);
        List<Map<String, Object>> allocations = jdbc.query("SELECT payment_id, invoice_id, amount, status FROM allocation"
                        + " WHERE proposal_id = ? ORDER BY payment_id, invoice_id",
                (rs, n) -> allocationMap(rs), proposalId);
        Set<Long> invoiceIds = new LinkedHashSet<>();
        for (Map<String, Object> a : allocations) invoiceIds.add(((Number) a.get("invoiceId")).longValue());
        List<Map<String, Object>> invoices = invoices(invoiceIds);
        return insert(proposalId, proposal, payments, invoices, allocations, event, actor, source, extras);
    }

    /**
     * Records a payment that has no proposal (a payment marked unmatched directly, or reopened from that
     * state). The snapshot contains the payment and any allocations still linked to it by payment id.
     */
    public long recordPayment(long paymentId, MatchEvent event, String actor, String source, Map<String, Object> extras) {
        List<Map<String, Object>> payments = jdbc.query("SELECT id, source, amount, currency, date, reference, utr,"
                        + " cheque_no, payer, narration, status, return_entry, proposable, needs_manual_entry,"
                        + " ocr_confidence::text AS ocr_confidence, approved_by FROM payment WHERE id = ?",
                (rs, n) -> paymentMap(rs), paymentId);
        if (payments.isEmpty()) return -1;
        List<Map<String, Object>> allocations = jdbc.query("SELECT payment_id, invoice_id, amount, status FROM allocation"
                        + " WHERE payment_id = ? AND status IN ('PROPOSED','CONFIRMED') ORDER BY invoice_id",
                (rs, n) -> allocationMap(rs), paymentId);
        Set<Long> invoiceIds = new LinkedHashSet<>();
        for (Map<String, Object> a : allocations) invoiceIds.add(((Number) a.get("invoiceId")).longValue());
        List<Map<String, Object>> invoices = invoices(invoiceIds);
        Map<String, Object> proposal = new LinkedHashMap<>();
        proposal.put("matchCase", null);
        proposal.put("difference", null);
        proposal.put("confidence", null);
        proposal.put("warning", false);
        proposal.put("edited", false);
        proposal.put("contested", false);
        proposal.put("evidence", "");
        return insert(null, proposal, payments, invoices, allocations, event, actor, source, extras);
    }

    private long insert(Long proposalId, Map<String, Object> proposal, List<Map<String, Object>> payments,
                        List<Map<String, Object>> invoices, List<Map<String, Object>> allocations, MatchEvent event,
                        String actor, String source, Map<String, Object> extras) {
        Instant now = Instant.now();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("event", event.name());
        root.put("proposalId", proposalId);
        root.put("matchCase", proposal.get("matchCase"));
        root.put("confidence", plain(proposal.get("confidence")));
        root.put("difference", plain(proposal.get("difference")));
        root.put("warning", proposal.get("warning"));
        root.put("edited", proposal.get("edited"));
        root.put("contested", proposal.get("contested"));
        root.put("evidence", proposal.get("evidence"));
        root.put("confirmedAt", proposal.get("confirmedAt"));
        root.put("confirmedBy", proposal.get("confirmedBy"));
        root.put("payments", payments);
        root.put("invoices", invoices);
        root.put("allocations", allocations);
        root.put("extras", MatchSnapshot.toExtrasNode(extras));
        root.put("settings", currentSettings());
        root.put("actor", actor);
        root.put("source", source);
        root.put("occurredAt", now.toString());
        String payload;
        try {
            payload = JSON.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalStateException("match history snapshot could not be written", e);
        }
        BigDecimal totalPayment = BigDecimal.ZERO;
        for (Map<String, Object> p : payments) {
            Object a = p.get("amount");
            if (a instanceof String s) totalPayment = totalPayment.add(new BigDecimal(s));
        }
        BigDecimal totalAllocated = BigDecimal.ZERO;
        for (Map<String, Object> a : allocations) {
            Object v = a.get("amount");
            if (v instanceof String s) totalAllocated = totalAllocated.add(new BigDecimal(s));
        }
        String currency = payments.isEmpty() ? null : (String) payments.get(0).get("currency");
        BigDecimal confidence = proposal.get("confidence") == null ? null
                : ((BigDecimal) proposal.get("confidence")).setScale(4, RoundingMode.HALF_EVEN);
        BigDecimal difference = (BigDecimal) proposal.get("difference");
        Long id = jdbc.queryForObject("INSERT INTO match_history(proposal_id, event, match_case, confidence, difference,"
                        + " total_payment, total_allocated, currency, actor, source, occurred_at, payload)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb) RETURNING id", Long.class,
                proposalId, event.name(), proposal.get("matchCase"), confidence, difference, totalPayment, totalAllocated,
                currency, actor, source, java.sql.Timestamp.from(now), payload);
        if (id == null) throw new IllegalStateException("match history was not written");
        for (Map<String, Object> p : payments) {
            jdbc.update("INSERT INTO match_history_payment(history_id, payment_id) VALUES (?, ?)", id, ((Number) p.get("id")).longValue());
        }
        for (Map<String, Object> i : invoices) {
            jdbc.update("INSERT INTO match_history_invoice(history_id, invoice_id) VALUES (?, ?)", id, ((Number) i.get("id")).longValue());
        }
        return id;
    }

    private Map<String, Object> currentSettings() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("amountTolerance", settings.get(SettingKey.AMOUNT_TOLERANCE));
        s.put("dateWindowDays", settings.get(SettingKey.DATE_WINDOW_DAYS));
        s.put("maxSplitInvoices", settings.get(SettingKey.MAX_SPLIT_INVOICES));
        s.put("confidenceLow", settings.get(SettingKey.CONFIDENCE_LOW));
        s.put("confidenceHigh", settings.get(SettingKey.CONFIDENCE_HIGH));
        s.put("ocrLowConfidence", settings.get(SettingKey.OCR_LOW_CONFIDENCE));
        return s;
    }

    private List<Map<String, Object>> invoices(Set<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query(con -> {
            PreparedStatement ps = con.prepareStatement("SELECT i.id, i.customer_id, c.external_ref, c.name AS customer_name,"
                    + " i.number, i.amount, i.currency, i.issue_date, i.due_date, i.remaining"
                    + " FROM invoice i JOIN customer c ON c.id = i.customer_id"
                    + " WHERE i.id = ANY(?) ORDER BY i.id");
            Array arr = con.createArrayOf("bigint", ids.toArray(new Long[0]));
            ps.setArray(1, arr);
            return ps;
        }, (rs, n) -> invoiceMap(rs));
    }

    private static Map<String, Object> proposalMap(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("matchCase", rs.getString("match_case"));
        m.put("difference", rs.getBigDecimal("difference"));
        m.put("confidence", rs.getBigDecimal("confidence"));
        m.put("warning", rs.getBoolean("warning"));
        m.put("edited", rs.getBoolean("edited"));
        m.put("contested", rs.getBoolean("contested"));
        m.put("evidence", rs.getString("evidence"));
        java.sql.Timestamp confirmedAt = rs.getTimestamp("confirmed_at");
        m.put("confirmedAt", confirmedAt == null ? null : confirmedAt.toInstant().toString());
        m.put("confirmedBy", rs.getString("confirmed_by"));
        return m;
    }

    private static Map<String, Object> paymentMap(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("source", rs.getString("source"));
        m.put("amount", plain(rs.getBigDecimal("amount")));
        m.put("currency", rs.getString("currency"));
        m.put("date", String.valueOf(rs.getObject("date", java.time.LocalDate.class)));
        m.put("reference", rs.getString("reference"));
        m.put("utr", rs.getString("utr"));
        m.put("chequeNo", rs.getString("cheque_no"));
        m.put("payer", rs.getString("payer"));
        m.put("narration", rs.getString("narration"));
        m.put("status", rs.getString("status"));
        m.put("returnEntry", rs.getBoolean("return_entry"));
        m.put("proposable", rs.getBoolean("proposable"));
        m.put("needsManualEntry", rs.getBoolean("needs_manual_entry"));
        String ocr = rs.getString("ocr_confidence");
        if (ocr == null) {
            m.put("ocrConfidence", null);
        } else {
            try {
                JsonNode node = JSON.readTree(ocr);
                m.put("ocrConfidence", node);
            } catch (Exception e) {
                m.put("ocrConfidence", ocr);
            }
        }
        m.put("approvedBy", rs.getString("approved_by"));
        return m;
    }

    private static Map<String, Object> invoiceMap(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", rs.getLong("id"));
        m.put("customerId", rs.getLong("customer_id"));
        m.put("customerExternalRef", rs.getString("external_ref"));
        m.put("customerName", rs.getString("customer_name"));
        m.put("number", rs.getString("number"));
        m.put("amount", plain(rs.getBigDecimal("amount")));
        m.put("currency", rs.getString("currency"));
        m.put("issueDate", String.valueOf(rs.getObject("issue_date", java.time.LocalDate.class)));
        m.put("dueDate", String.valueOf(rs.getObject("due_date", java.time.LocalDate.class)));
        m.put("remaining", plain(rs.getBigDecimal("remaining")));
        return m;
    }

    private static Map<String, Object> allocationMap(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paymentId", rs.getLong("payment_id"));
        m.put("invoiceId", rs.getLong("invoice_id"));
        m.put("amount", plain(rs.getBigDecimal("amount")));
        m.put("status", rs.getString("status"));
        return m;
    }

    private static String plain(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal b) return b.toPlainString();
        return value.toString();
    }
}
