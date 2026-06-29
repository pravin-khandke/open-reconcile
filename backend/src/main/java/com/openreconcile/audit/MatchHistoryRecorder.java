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
}
