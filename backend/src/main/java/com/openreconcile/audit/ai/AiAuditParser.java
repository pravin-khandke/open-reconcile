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

    private static JsonNode readObject(String content) {
        if (content == null) throw new AiCallException("the AI audit returned an empty answer");
        String text = content.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) throw new AiCallException("the AI audit answer is not a JSON object");
        try {
            JsonNode node = JSON.readTree(text.substring(start, end + 1));
            if (node == null || !node.isObject()) throw new AiCallException("the AI audit answer is not a JSON object");
            return node;
        } catch (AiCallException e) {
            throw e;
        } catch (Exception e) {
            throw new AiCallException("the AI audit answer is not valid JSON");
        }
    }

    private static MatchSnapshot resolve(List<MatchSnapshot> records, Long proposalId, Long paymentId) {
        if (proposalId != null) {
            for (MatchSnapshot m : records) {
                if (proposalId.equals(m.proposalId()) && (paymentId == null || m.payment(paymentId).isPresent())) {
                    return m;
                }
            }
            return null;   // a proposal id the model was not shown is a hallucination
        }
        if (paymentId != null) {
            for (MatchSnapshot m : records) {
                if (m.payment(paymentId).isPresent()) return m;
            }
        }
        return null;
    }

    private static Long number(JsonNode n, String field) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) return null;
        if (v.isIntegralNumber()) return v.asLong();
        if (v.isTextual()) {
            try {
                return Long.parseLong(v.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static String text(JsonNode n, String field, String fallback) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull()) return fallback;
        String s = v.asText("").trim();
        return s.isEmpty() ? fallback : s;
    }

    private static String ruleCode(String raw) {
        String s = raw == null ? "" : raw.trim().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9_]+", "_");
        s = s.replaceAll("^_+|_+$", "");
        if (s.isEmpty()) s = "FINDING";
        if (!s.startsWith("AI_")) s = "AI_" + s;
        return cap(s, 64);
    }

    private static String cap(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
