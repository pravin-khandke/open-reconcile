package com.openreconcile.audit;

import com.openreconcile.admin.AuditService;
import com.openreconcile.admin.SettingKey;
import com.openreconcile.admin.SettingsService;
import com.openreconcile.ai.AiAvailability;
import com.openreconcile.audit.ai.AiMatchAuditor;
import com.openreconcile.audit.rules.DeterministicRule;
import com.openreconcile.audit.rules.RuleRegistry;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Runs the match audit. Deterministic rules always run first and never touch an AI service. The AI
 * audit is optional: it runs only when requested, switched on in the settings and configured with an
 * API key. Every run is stored with its findings; findings never modify a payment or a match, a person
 * acknowledges or dismisses them.
 */
@Service
public class MatchAuditService {
    private static final Logger log = LoggerFactory.getLogger(MatchAuditService.class);
    static final String AI_SKIPPED = "SKIPPED";
    static final String AI_DISABLED = "DISABLED";
    static final String AI_UNAVAILABLE = "UNAVAILABLE";
    static final String AI_DONE = "DONE";
    static final String AI_FAILED = "FAILED";

    private final JdbcTemplate jdbc;
    private final SettingsService settings;
    private final RuleRegistry rules;
    private final MatchAuditRepository repo;
    private final AiMatchAuditor aiAuditor;
    private final AiAvailability aiAvailability;
    private final AuditService audit;
    private volatile Clock clock = Clock.systemUTC();

    public MatchAuditService(JdbcTemplate jdbc, SettingsService settings, RuleRegistry rules, MatchAuditRepository repo,
                             AiMatchAuditor aiAuditor, AiAvailability aiAvailability, AuditService audit) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.rules = rules;
        this.repo = repo;
        this.aiAuditor = aiAuditor;
        this.aiAvailability = aiAvailability;
        this.audit = audit;
    }

    /** Test seam for the audit date used by the future dated rule. */
    void setClock(Clock clock) {
        this.clock = clock;
    }
}
