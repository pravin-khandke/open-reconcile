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
}
