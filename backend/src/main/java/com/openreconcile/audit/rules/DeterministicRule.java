package com.openreconcile.audit.rules;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.FindingDraft;
import java.util.List;

/**
 * One deterministic audit rule. A rule is a pure function of the match snapshots and the audit date:
 * it never calls an AI model, never changes a payment and always returns the same findings for the
 * same input. Rules are Spring components discovered automatically by {@link RuleRegistry}.
 */
public interface DeterministicRule {
    /** Stable uppercase code stored on findings, for example {@code AMOUNT_MISMATCH}. */
    String code();

    /** Short human title, for example "Payment and allocations differ". */
    String title();

    /** Evaluates the rule over all active matches in the context. */
    List<FindingDraft> evaluate(AuditContext context);
}
