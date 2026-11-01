package com.openreconcile.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Stores audit runs and findings. Findings are upserted by a stable key so repeated runs update the
 * existing open finding (times seen) instead of flooding the table; a resolved finding stays resolved
 * while the same history row and rule keep reporting it.
 */
@Repository
public class MatchAuditRepository {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_PAGE_SIZE = 100;

    private final JdbcTemplate jdbc;

    public MatchAuditRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public long createRun(String triggerType, String requestedBy) {
        Long id = jdbc.queryForObject("INSERT INTO match_audit_run(trigger_type, requested_by) VALUES (?, ?) RETURNING id",
                Long.class, triggerType, requestedBy);
        if (id == null) throw new IllegalStateException("audit run was not created");
        return id;
    }

    public void finishRun(long runId, int recordsScanned, String aiStatus, String aiModel, String aiMessage) {
        jdbc.update("UPDATE match_audit_run SET finished_at = now(), records_scanned = ?,"
                        + " deterministic_findings = (SELECT count(*) FROM match_audit_finding WHERE run_id = ? AND source = 'DETERMINISTIC'),"
                        + " ai_findings = (SELECT count(*) FROM match_audit_finding WHERE run_id = ? AND source = 'AI'),"
                        + " ai_status = ?, ai_model = ?, ai_message = ? WHERE id = ?",
                recordsScanned, runId, runId, aiStatus, aiModel, aiMessage, runId);
    }

    /** Inserts or refreshes findings for a run and returns the findings attached to the run. */
    public List<FindingView> upsertFindings(long runId, List<FindingDraft> drafts) {
        for (FindingDraft d : drafts) {
            String ruleCode = cap(sanitizeRule(d.ruleCode(), d.source()), 64);
            String title = cap(d.title() == null || d.title().isBlank() ? ruleCode : d.title(), 255);
            String detail = d.detail() == null ? "" : d.detail();
            String discriminator = cap(d.discriminator(), 128);
            String evidence;
            try {
                evidence = JSON.writeValueAsString(d.evidence() == null ? java.util.Map.of() : d.evidence());
            } catch (Exception e) {
                evidence = "{}";
            }
            String key = findingKey(d.source(), ruleCode, d.historyId(), d.proposalId(), d.paymentId(), d.invoiceId(),
                    discriminator);
            jdbc.queryForObject("INSERT INTO match_audit_finding(run_id, source, rule_code, severity, history_id, proposal_id,"
                            + " payment_id, invoice_id, title, detail, evidence, finding_key, discriminator)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)"
                            + " ON CONFLICT (finding_key) DO UPDATE SET run_id = EXCLUDED.run_id,"
                            + " severity = EXCLUDED.severity, title = EXCLUDED.title, detail = EXCLUDED.detail,"
                            + " evidence = EXCLUDED.evidence, times_seen = match_audit_finding.times_seen + 1,"
                            + " last_seen_at = now() RETURNING id", Long.class,
                    runId, d.source().name(), ruleCode, d.severity().name(), d.historyId(), d.proposalId(),
                    d.paymentId(), d.invoiceId(), title, detail, evidence, key, discriminator);
        }
        return findingsForRun(runId);
    }

    public List<FindingView> findingsForRun(long runId) {
        return new ArrayList<>(jdbc.query("SELECT id, run_id, source, rule_code, severity, history_id, proposal_id,"
                        + " payment_id, invoice_id, title, detail, evidence::text AS evidence, status, times_seen,"
                        + " created_at, last_seen_at, resolved_by, resolved_at, resolution_note"
                        + " FROM match_audit_finding WHERE run_id = ?"
                        + " ORDER BY CASE severity WHEN 'CRITICAL' THEN 2 WHEN 'WARNING' THEN 1 ELSE 0 END DESC, id",
                (rs, n) -> mapFinding(rs), runId));
    }

    public FindingPage listFindings(FindingStatus status, Long runId, Integer page, Integer size) {
        int p = page == null || page < 0 ? 0 : page;
        int s = size == null || size <= 0 ? 20 : Math.min(size, MAX_PAGE_SIZE);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (status != null) {
            where.append(" AND status = ?");
            args.add(status.name());
        }
        if (runId != null) {
            where.append(" AND run_id = ?");
            args.add(runId);
        }
        String from = " FROM match_audit_finding" + where;
        Long total = jdbc.queryForObject("SELECT count(*)" + from, Long.class, args.toArray());
        long totalElements = total == null ? 0 : total;
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + s - 1) / s);
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((long) p * s);
        List<FindingView> rows = jdbc.query("SELECT id, run_id, source, rule_code, severity, history_id, proposal_id,"
                        + " payment_id, invoice_id, title, detail, evidence::text AS evidence, status, times_seen,"
                        + " created_at, last_seen_at, resolved_by, resolved_at, resolution_note"
                        + from + " ORDER BY CASE severity WHEN 'CRITICAL' THEN 2 WHEN 'WARNING' THEN 1 ELSE 0 END DESC, id DESC"
                        + " LIMIT ? OFFSET ?", (rs, n) -> mapFinding(rs), pageArgs.toArray());
        return new FindingPage(rows, p, s, totalElements, totalPages);
    }
}
