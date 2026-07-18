package com.openreconcile.audit;

import com.openreconcile.AbstractPostgresTest;
import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.matching.MatchCase;
import com.openreconcile.matching.MatchProposal;
import com.openreconcile.matching.MatchProposal.ProposedAllocation;
import com.openreconcile.matching.ProposalStore;
import com.openreconcile.review.ReviewModels.ApproveRequest;
import com.openreconcile.review.ReviewService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Empties match history and audit tables and offers builders for payments, invoices and proposals. */
@SpringBootTest
abstract class AuditTestBase extends AbstractPostgresTest {
    static final LocalDate DAY = LocalDate.of(2025, 1, 15);

    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected SettingsService settings;
    @Autowired protected ProposalStore store;
    @Autowired protected TransactionTemplate tx;
    @Autowired protected ReviewService review;
    @Autowired protected MatchHistoryRecorder history;
    @Autowired protected MatchHistoryService historyService;
    @Autowired protected MatchAuditService audit;
    @Autowired protected MatchAuditRepository auditRepo;
    @Autowired protected AuditService auditLog;

    @BeforeEach
    void emptyAuditTables() {
        jdbc.update("DELETE FROM match_audit_finding");
        jdbc.update("DELETE FROM match_audit_run");
        jdbc.update("DELETE FROM match_history");
        jdbc.update("DELETE FROM allocation");
        jdbc.update("DELETE FROM proposal");
        jdbc.update("DELETE FROM payment");
        jdbc.update("DELETE FROM invoice");
        jdbc.update("DELETE FROM customer");
        jdbc.update("DELETE FROM import_file");
        jdbc.update("DELETE FROM audit_log WHERE action LIKE 'AUDIT_FINDING_%'");
        settings.apply(Map.of(
                SettingKey.OCR_ENGINE.name(), SettingKey.OCR_ENGINE.defaultValue(),
                SettingKey.AI_AUDIT_ENABLED.name(), SettingKey.AI_AUDIT_ENABLED.defaultValue(),
                SettingKey.AI_AUDIT_MAX_RECORDS.name(), SettingKey.AI_AUDIT_MAX_RECORDS.defaultValue(),
                SettingKey.AMOUNT_TOLERANCE.name(), SettingKey.AMOUNT_TOLERANCE.defaultValue(),
                SettingKey.DATE_WINDOW_DAYS.name(), SettingKey.DATE_WINDOW_DAYS.defaultValue(),
                SettingKey.CONFIDENCE_LOW.name(), SettingKey.CONFIDENCE_LOW.defaultValue(),
                SettingKey.CONFIDENCE_HIGH.name(), SettingKey.CONFIDENCE_HIGH.defaultValue()), "test");
    }
}
