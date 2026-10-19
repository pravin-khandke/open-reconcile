package com.openreconcile.audit.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.openreconcile.ai.AiCallException;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates the model's audit answer against the matches it was shown. A finding that points at an id
 * not present in the input is dropped (the model may not invent payments), severity and rule codes are
 * normalized, text lengths are capped and duplicates are removed. The output always has source AI.
 */
public final class AiAuditParser {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_FINDINGS = 20;
    private static final int MAX_TITLE = 255;
    private static final int MAX_DETAIL = 2000;

    private AiAuditParser() {}

    public static List<FindingDraft> parse(String content, List<MatchSnapshot> records) {
        JsonNode root = readObject(content);
        JsonNode findings = root.path("findings");
        if (!findings.isArray()) throw new AiCallException("the AI audit answer has no findings list");
        List<FindingDraft> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode f : findings) {
            if (out.size() >= MAX_FINDINGS) break;
            if (!f.isObject()) continue;
            Long proposalId = number(f, "proposalId");
            Long paymentId = number(f, "paymentId");
            Long invoiceId = number(f, "invoiceId");
            MatchSnapshot record = resolve(records, proposalId, paymentId);
            if (record == null) continue;
            if (paymentId != null && record.payment(paymentId).isEmpty()) continue;
            if (invoiceId != null && record.invoice(invoiceId).isEmpty()) invoiceId = null;
            String rawRule = text(f, "ruleCode", text(f, "rule", text(f, "code", "")));
            String ruleCode = ruleCode(rawRule);
            String title = cap(text(f, "title", text(f, "summary", ruleCode)), MAX_TITLE);
            String detail = cap(text(f, "detail", text(f, "reason", text(f, "message", title))), MAX_DETAIL);
            if (detail.isBlank()) continue;
            AuditSeverity severity = AuditSeverity.parse(text(f, "severity", "WARNING"), AuditSeverity.WARNING);
            Map<String, Object> evidence = new LinkedHashMap<>();
            JsonNode conf = f.get("confidence");
            if (conf != null && conf.isNumber() && Double.isFinite(conf.asDouble())) {
                evidence.put("aiConfidence", Math.max(0, Math.min(1, conf.asDouble())));
            }
            if (!rawRule.isBlank()) evidence.put("aiRuleCode", cap(rawRule.trim(), 64));
            String key = ruleCode + "|" + record.historyId() + "|" + paymentId + "|" + invoiceId + "|" + title;
            if (!seen.add(key)) continue;
            out.add(FindingDraft.ai(ruleCode, severity, record, paymentId, invoiceId, title, detail, evidence));
        }
        return out;
    }
}
