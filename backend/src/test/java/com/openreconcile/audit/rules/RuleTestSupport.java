package com.openreconcile.audit.rules;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.time.LocalDate;
import java.util.List;

/** Runs one deterministic rule over snapshots at a fixed audit date. */
final class RuleTestSupport {
    static final LocalDate TODAY = LocalDate.of(2025, 2, 1);

    private RuleTestSupport() {}

    static List<FindingDraft> evaluate(DeterministicRule rule, MatchSnapshot... snapshots) {
        return rule.evaluate(new AuditContext(List.of(snapshots), TODAY));
    }

    static List<FindingDraft> evaluate(DeterministicRule rule, LocalDate today, MatchSnapshot... snapshots) {
        return rule.evaluate(new AuditContext(List.of(snapshots), today));
    }
}
