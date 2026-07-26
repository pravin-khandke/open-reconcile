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
}
