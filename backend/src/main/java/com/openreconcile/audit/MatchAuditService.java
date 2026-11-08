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

    /**
     * Evaluates every deterministic rule over the active matches and, when requested and enabled, the
     * AI audit. Returns the run summary and the findings touched by the run.
     */
    public AuditRunResult run(String actor, boolean includeAi) {
        long runId = repo.createRun("MANUAL", actor);
        String aiStatus = AI_SKIPPED;
        String aiModel = null;
        String aiMessage = null;
        int records = 0;
        try {
            List<MatchSnapshot> active = loadActiveSnapshots();
            records = active.size();
            AuditContext ctx = new AuditContext(active, LocalDate.now(clock));
            List<FindingDraft> det = new ArrayList<>();
            for (DeterministicRule rule : rules.rules()) {
                List<FindingDraft> found = rule.evaluate(ctx);
                if (found != null) det.addAll(found);
            }
            repo.upsertFindings(runId, det);

            if (!includeAi) {
                aiStatus = AI_SKIPPED;
                aiMessage = "AI audit not requested";
            } else if (!"true".equals(settings.get(SettingKey.AI_AUDIT_ENABLED))) {
                aiStatus = AI_DISABLED;
                aiMessage = "AI audit is switched off in the settings";
            } else if (aiAvailability.unavailableReason() != null) {
                aiStatus = AI_UNAVAILABLE;
                aiMessage = aiAvailability.unavailableReason();
            } else if (active.isEmpty()) {
                aiStatus = AI_SKIPPED;
                aiMessage = "no active matches to review";
            } else {
                aiModel = aiAvailability.model();
                try {
                    int max = Math.max(1, settings.getInt(SettingKey.AI_AUDIT_MAX_RECORDS));
                    List<MatchSnapshot> subset = active.stream()
                            .sorted(Comparator.comparingLong(MatchSnapshot::historyId).reversed())
                            .limit(max)
                            .sorted(Comparator.comparingLong(MatchSnapshot::historyId))
                            .toList();
                    List<FindingDraft> ai = aiAuditor.audit(subset);
                    repo.upsertFindings(runId, ai == null ? List.of() : ai);
                    aiStatus = AI_DONE;
                    aiMessage = subset.size() + " match record(s) sent to " + aiModel;
                } catch (RuntimeException e) {
                    aiStatus = AI_FAILED;
                    aiMessage = safeMessage(e);
                    log.warn("AI audit failed on run {}: {}", runId, aiMessage);
                }
            }
            repo.finishRun(runId, records, aiStatus, aiModel, aiMessage);
            return new AuditRunResult(repo.run(runId), repo.findingsForRun(runId));
        } catch (RuntimeException e) {
            try {
                repo.finishRun(runId, records, aiStatus, aiModel, "audit run failed (" + e.getClass().getSimpleName() + ")");
            } catch (RuntimeException ignored) {
                // keep the original error
            }
            throw e;
        }
    }
}
