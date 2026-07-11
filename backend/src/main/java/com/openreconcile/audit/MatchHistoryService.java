package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the match history table: paged list with filters and the full snapshot of one row. */
@Service
public class MatchHistoryService {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcTemplate jdbc;

    public MatchHistoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public HistoryPage list(Long paymentId, Long invoiceId, Long proposalId, String event, Integer page, Integer size) {
        int p = page == null || page < 0 ? 0 : page;
        int s = size == null || size <= 0 ? 20 : Math.min(size, MAX_PAGE_SIZE);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (proposalId != null) {
            where.append(" AND h.proposal_id = ?");
            args.add(proposalId);
        }
        if (event != null && !event.isBlank()) {
            String e = event.trim().toUpperCase(Locale.ROOT);
            if (!isKnownEvent(e)) throw AuditException.badRequest("unknown match history event " + event);
            where.append(" AND h.event = ?");
            args.add(e);
        }
        if (paymentId != null) {
            where.append(" AND EXISTS (SELECT 1 FROM match_history_payment hp WHERE hp.history_id = h.id AND hp.payment_id = ?)");
            args.add(paymentId);
        }
        if (invoiceId != null) {
            where.append(" AND EXISTS (SELECT 1 FROM match_history_invoice hi WHERE hi.history_id = h.id AND hi.invoice_id = ?)");
            args.add(invoiceId);
        }
        String from = " FROM match_history h" + where;
        Long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, args.toArray());
        long totalElements = total == null ? 0 : total;
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + s - 1) / s);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((long) p * s);
        List<HistoryView> rows = new ArrayList<>(jdbc.query(
                "SELECT h.id, h.proposal_id, h.event, h.match_case, h.confidence, h.difference,"
                        + " h.total_payment, h.total_allocated, h.currency, h.actor, h.source, h.occurred_at"
                        + from + " ORDER BY h.id DESC LIMIT ? OFFSET ?",
                (rs, n) -> mapRow(rs), pageArgs.toArray()));
        fillIds(rows);
        return new HistoryPage(rows, p, s, totalElements, totalPages);
    }

    @Transactional(readOnly = true)
    public HistoryDetail get(long id) {
        List<Map<String, Object>> rows = jdbc.query(
                "SELECT id, proposal_id, event, match_case, confidence, difference, total_payment, total_allocated,"
                        + " currency, actor, source, occurred_at, payload::text AS payload FROM match_history WHERE id = ?",
                (rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("view", mapRow(rs));
                    m.put("payload", rs.getString("payload"));
                    return m;
                }, id);
        if (rows.isEmpty()) throw AuditException.notFound("match history row " + id + " not found");
        List<HistoryView> one = new ArrayList<>();
        one.add((HistoryView) rows.get(0).get("view"));
        fillIds(one);
        JsonNode payload;
        try {
            payload = JSON.readTree((String) rows.get(0).get("payload"));
        } catch (Exception e) {
            throw new IllegalStateException("stored match history payload is not valid JSON", e);
        }
        return new HistoryDetail(one.get(0), payload);
    }

    private static boolean isKnownEvent(String value) {
        try {
            MatchEvent.valueOf(value);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static HistoryView mapRow(ResultSet rs) throws SQLException {
        Timestamp at = rs.getTimestamp("occurred_at");
        return new HistoryView(rs.getLong("id"),
                rs.getObject("proposal_id") == null ? null : rs.getLong("proposal_id"),
                rs.getString("event"), rs.getString("match_case"), rs.getBigDecimal("confidence"),
                rs.getBigDecimal("difference"), rs.getBigDecimal("total_payment"), rs.getBigDecimal("total_allocated"),
                rs.getString("currency"), rs.getString("actor"), rs.getString("source"),
                at == null ? null : at.toInstant(), List.of(), List.of());
    }

    private void fillIds(List<HistoryView> rows) {
        if (rows.isEmpty()) return;
        Map<Long, List<Long>> payments = new LinkedHashMap<>();
        Map<Long, List<Long>> invoices = new LinkedHashMap<>();
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) in.append(',');
            in.append('?');
        }
        Object[] ids = rows.stream().map(HistoryView::id).toArray();
        org.springframework.jdbc.core.RowCallbackHandler payRows = rs ->
                payments.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
        org.springframework.jdbc.core.RowCallbackHandler invRows = rs ->
                invoices.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getLong(2));
        jdbc.query("SELECT history_id, payment_id FROM match_history_payment WHERE history_id IN (" + in
                + ") ORDER BY history_id, payment_id", payRows, ids);
        jdbc.query("SELECT history_id, invoice_id FROM match_history_invoice WHERE history_id IN (" + in
                + ") ORDER BY history_id, invoice_id", invRows, ids);
        for (int i = 0; i < rows.size(); i++) {
            HistoryView r = rows.get(i);
            rows.set(i, new HistoryView(r.id(), r.proposalId(), r.event(), r.matchCase(), r.confidence(), r.difference(),
                    r.totalPayment(), r.totalAllocated(), r.currency(), r.actor(), r.source(), r.occurredAt(),
                    payments.getOrDefault(r.id(), List.of()), invoices.getOrDefault(r.id(), List.of())));
        }
    }
}
