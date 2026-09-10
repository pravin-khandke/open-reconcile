package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** A match below the configured low confidence threshold is worth a second look; it is never blocked here. */
@Component
public class LowConfidenceMatchRule implements DeterministicRule {
    public static final String CODE = "LOW_CONFIDENCE_MATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Match confidence is low"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            BigDecimal threshold = m.settings().confidenceLow();
            BigDecimal confidence = m.confidence() == null ? BigDecimal.ZERO : m.confidence();
            if (confidence.compareTo(threshold) < 0) {
                out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, null, null, "",
                        "Match confidence is low",
                        "this " + m.event().toLowerCase() + " match has confidence " + confidence.toPlainString()
                                + ", below the low threshold " + threshold.toPlainString(),
                        evidence("confidence", confidence.toPlainString(), "threshold", threshold.toPlainString(),
                                "matchCase", m.matchCase())));
            }
        }
        return out;
    }
}
