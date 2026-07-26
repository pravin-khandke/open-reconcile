package com.openreconcile.audit;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A finding produced by a rule or by the AI audit before it is stored. The discriminator separates two
 * findings of the same rule on the same payment or invoice; it is part of the stable finding key used
 * to avoid creating duplicate open findings on repeated runs.
 */
public record FindingDraft(AuditSource source,
                           String ruleCode,
                           AuditSeverity severity,
                           Long historyId,
                           Long proposalId,
                           Long paymentId,
                           Long invoiceId,
                           String discriminator,
                           String title,
                           String detail,
                           Map<String, Object> evidence) {
    public FindingDraft {
        source = source == null ? AuditSource.DETERMINISTIC : source;
        discriminator = discriminator == null ? "" : discriminator;
        title = title == null ? "" : title;
        detail = detail == null ? "" : detail;
        evidence = evidence == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(evidence));
    }

    /** A deterministic finding about one snapshot. */
    public static FindingDraft deterministic(String ruleCode, AuditSeverity severity, MatchSnapshot m,
                                             Long paymentId, Long invoiceId, String discriminator,
                                             String title, String detail, Map<String, Object> evidence) {
        return new FindingDraft(AuditSource.DETERMINISTIC, ruleCode, severity, m.historyId(), m.proposalId(),
                paymentId, invoiceId, discriminator, title, detail, evidence);
    }

    /** An AI finding. The rule code is already prefixed and sanitized by the parser. */
    public static FindingDraft ai(String ruleCode, AuditSeverity severity, MatchSnapshot m, Long paymentId,
                                  Long invoiceId, String title, String detail, Map<String, Object> evidence) {
        return new FindingDraft(AuditSource.AI, ruleCode, severity, m.historyId(), m.proposalId(), paymentId,
                invoiceId, "ai", title, detail, evidence);
    }
}
