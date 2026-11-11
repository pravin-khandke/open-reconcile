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

    public FindingPage findings(FindingStatus status, Long runId, Integer page, Integer size) {
        return repo.listFindings(status, runId, page, size);
    }

    public AuditRunPage runs(Integer page, Integer size) {
        return repo.listRuns(page, size);
    }

    public AuditRunResult runResult(long runId) {
        return new AuditRunResult(repo.run(runId), repo.findingsForRun(runId));
    }

    public FindingView resolve(long findingId, FindingStatus status, String note, String actor) {
        if (status != FindingStatus.ACKNOWLEDGED && status != FindingStatus.DISMISSED) {
            throw AuditException.badRequest("a finding can only be acknowledged or dismissed");
        }
        FindingView current = repo.findFinding(findingId)
                .orElseThrow(() -> AuditException.notFound("audit finding " + findingId + " not found"));
        if (!FindingStatus.OPEN.name().equals(current.status())) {
            throw AuditException.conflict("ALREADY_RESOLVED", "audit finding " + findingId + " is already "
                    + current.status().toLowerCase(Locale.ROOT));
        }
        String clean = cleanNote(note);
        FindingView updated = repo.resolve(findingId, status, actor, clean)
                .orElseThrow(() -> AuditException.conflict("ALREADY_RESOLVED",
                        "audit finding " + findingId + " was resolved by someone else, reload it"));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", status.name());
        detail.put("ruleCode", updated.ruleCode());
        detail.put("severity", updated.severity());
        if (clean != null) detail.put("note", clean);
        audit.record(actor, "AUDIT_FINDING_" + status.name(), "audit_finding", String.valueOf(findingId),
                com.openreconcile.admin.AuditDetails.of()
                        .put("status", status.name()).put("ruleCode", updated.ruleCode())
                        .put("severity", updated.severity()).put("note", clean).json());
        return updated;
    }

    public List<RuleInfo> rulesCatalog() {
        List<RuleInfo> out = new ArrayList<>();
        for (DeterministicRule r : rules.rules()) out.add(new RuleInfo(r.code(), r.title()));
        return out;
    }

    /** Latest snapshot of every proposal whose latest event represents a live or approved match. */
    List<MatchSnapshot> loadActiveSnapshots() {
        List<Object[]> rows = jdbc.query(
                "SELECT DISTINCT ON (proposal_id) id, payload::text FROM match_history"
                        + " WHERE proposal_id IS NOT NULL ORDER BY proposal_id, id DESC",
                (rs, n) -> new Object[] {rs.getLong(1), rs.getString(2)});
        List<MatchSnapshot> active = new ArrayList<>();
        for (Object[] row : rows) {
            long id = (Long) row[0];
            MatchSnapshot m = MatchSnapshot.fromPayload(id, (String) row[1]).orElse(null);
            if (m == null || m.event() == null) continue;
            MatchEvent event;
            try {
                event = MatchEvent.valueOf(m.event().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (!event.isActiveMatch()) continue;
            if (event == MatchEvent.UNLINKED && m.extras().path("result").asText("").startsWith("payment sent back")) {
                continue;
            }
            active.add(m);
        }
        active.sort(Comparator.comparingLong(MatchSnapshot::historyId));
        return active;
    }

    private static String cleanNote(String note) {
        if (note == null) return null;
        String t = note.trim();
        if (t.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) {
            throw AuditException.badRequest("note must not contain control characters");
        }
        if (t.length() > 500) throw AuditException.badRequest("note is too long, the limit is 500 characters");
        return t.isEmpty() ? null : t;
    }

    private static String safeMessage(RuntimeException e) {
        String m = e.getMessage();
        if (m == null || m.isBlank()) m = e.getClass().getSimpleName();
        m = m.replaceAll("[\\r\\n]+", " ");
        return m.length() <= 500 ? m : m.substring(0, 500);
    }
}
