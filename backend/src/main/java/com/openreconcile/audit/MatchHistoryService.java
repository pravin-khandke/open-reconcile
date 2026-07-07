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
}
