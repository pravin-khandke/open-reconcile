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

    public Optional<FindingView> findFinding(long id) {
        List<FindingView> rows = jdbc.query("SELECT id, run_id, source, rule_code, severity, history_id, proposal_id,"
                + " payment_id, invoice_id, title, detail, evidence::text AS evidence, status, times_seen,"
                + " created_at, last_seen_at, resolved_by, resolved_at, resolution_note"
                + " FROM match_audit_finding WHERE id = ?", (rs, n) -> mapFinding(rs), id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /** Moves an OPEN finding to ACKNOWLEDGED or DISMISSED. Returns empty when it was not OPEN. */
    public Optional<FindingView> resolve(long id, FindingStatus status, String actor, String note) {
        int changed = jdbc.update("UPDATE match_audit_finding SET status = ?, resolved_by = ?, resolved_at = now(),"
                        + " resolution_note = ? WHERE id = ? AND status = 'OPEN'",
                status.name(), actor, note == null ? null : cap(note, 500), id);
        if (changed == 0) return Optional.empty();
        return findFinding(id);
    }

    public AuditRunView run(long id) {
        List<AuditRunView> rows = jdbc.query("SELECT id, trigger_type, requested_by, started_at, finished_at, records_scanned,"
                        + " deterministic_findings, ai_findings, ai_status, ai_model, ai_message"
                        + " FROM match_audit_run WHERE id = ?", (rs, n) -> mapRun(rs), id);
        if (rows.isEmpty()) throw AuditException.notFound("audit run " + id + " not found");
        return rows.get(0);
    }

    public AuditRunPage listRuns(Integer page, Integer size) {
        int p = page == null || page < 0 ? 0 : page;
        int s = size == null || size <= 0 ? 20 : Math.min(size, MAX_PAGE_SIZE);
        Long total = jdbc.queryForObject("SELECT count(*) FROM match_audit_run", Long.class);
        long totalElements = total == null ? 0 : total;
        int totalPages = totalElements == 0 ? 0 : (int) ((totalElements + s - 1) / s);
        List<AuditRunView> rows = new ArrayList<>(jdbc.query("SELECT id, trigger_type, requested_by, started_at, finished_at,"
                        + " records_scanned, deterministic_findings, ai_findings, ai_status, ai_model, ai_message"
                        + " FROM match_audit_run ORDER BY id DESC LIMIT ? OFFSET ?",
                (rs, n) -> mapRun(rs), s, (long) p * s));
        return new AuditRunPage(rows, p, s, totalElements, totalPages);
    }

    public java.util.Map<String, Integer> countsForRun(long runId) {
        return jdbc.queryForObject("SELECT count(*) FILTER (WHERE source = 'DETERMINISTIC') AS det,"
                        + " count(*) FILTER (WHERE source = 'AI') AS ai FROM match_audit_finding WHERE run_id = ?",
                (rs, n) -> java.util.Map.of("det", rs.getInt("det"), "ai", rs.getInt("ai")), runId);
    }

    private static FindingView mapFinding(ResultSet rs) throws SQLException {
        JsonNode evidence = null;
        String raw = rs.getString("evidence");
        if (raw != null && !raw.isBlank()) {
            try {
                evidence = JSON.readTree(raw);
            } catch (Exception ignored) {
                evidence = null;
            }
        }
        return new FindingView(rs.getLong("id"), rs.getLong("run_id"), rs.getString("source"),
                rs.getString("rule_code"), rs.getString("severity"),
                nullableLong(rs, "history_id"), nullableLong(rs, "proposal_id"),
                nullableLong(rs, "payment_id"), nullableLong(rs, "invoice_id"),
                rs.getString("title"), rs.getString("detail"), evidence, rs.getString("status"),
                rs.getInt("times_seen"), instant(rs.getTimestamp("created_at")), instant(rs.getTimestamp("last_seen_at")),
                rs.getString("resolved_by"), instant(rs.getTimestamp("resolved_at")), rs.getString("resolution_note"));
    }

    private static AuditRunView mapRun(ResultSet rs) throws SQLException {
        return new AuditRunView(rs.getLong("id"), rs.getString("trigger_type"), rs.getString("requested_by"),
                instant(rs.getTimestamp("started_at")), instant(rs.getTimestamp("finished_at")),
                rs.getInt("records_scanned"), rs.getInt("deterministic_findings"), rs.getInt("ai_findings"),
                rs.getString("ai_status"), rs.getString("ai_model"), rs.getString("ai_message"));
    }

    private static Long nullableLong(ResultSet rs, String col) throws SQLException {
        long v = rs.getLong(col);
        return rs.wasNull() ? null : v;
    }

    private static Instant instant(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    private static String sanitizeRule(String raw, AuditSource source) {
        String s = raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9_]+", "_");
        s = s.replaceAll("^_+|_+$", "");
        if (s.isEmpty()) s = source == AuditSource.AI ? "AI_FINDING" : "RULE";
        if (source == AuditSource.AI && !s.startsWith("AI_")) s = "AI_" + s;
        return s;
    }

    private static String cap(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    static String findingKey(AuditSource source, String ruleCode, Long historyId, Long proposalId, Long paymentId,
                             Long invoiceId, String discriminator) {
        String text = source.name() + "|" + ruleCode + "|" + historyId + "|" + proposalId + "|" + paymentId + "|"
                + invoiceId + "|" + discriminator;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
