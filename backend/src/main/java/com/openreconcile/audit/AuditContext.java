package com.openreconcile.audit;

import java.time.LocalDate;
import java.util.List;

/**
 * The input of one deterministic rule evaluation: every active match snapshot found in the history
 * and the audit date. Cross-record rules look at all matches; per-record rules look at one of them.
 */
public record AuditContext(List<MatchSnapshot> matches, LocalDate today) {
    public AuditContext {
        matches = matches == null ? List.of() : List.copyOf(matches);
        today = today == null ? LocalDate.now() : today;
    }
}
