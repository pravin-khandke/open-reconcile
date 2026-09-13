package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * A check read by OCR with fields below the confidence threshold must be checked by a person before
 * approval. Approval records an acknowledgement; without one the finding is critical for an approved
 * match and a warning for a pending proposal.
 */
@Component
public class LowOcrConfidenceRule implements DeterministicRule {
    public static final String CODE = "LOW_OCR_CONFIDENCE";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Low confidence OCR field in a match"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            if (m.isApproved() && m.acknowledgedLowConfidence()) continue;
            for (SnapshotPayment p : m.payments()) {
                if (p.lowOcrFields().isEmpty()) continue;
                String fields = String.join(", ", new TreeSet<>(p.lowOcrFields()));
                AuditSeverity severity = m.isApproved() ? AuditSeverity.CRITICAL : AuditSeverity.WARNING;
                out.add(FindingDraft.deterministic(CODE, severity, m, p.id(), null, "",
                        "Low confidence OCR field in a match",
                        "payment " + p.id() + " was read by OCR with low confidence fields (" + fields + ") and "
                                + (m.isApproved() ? "the approval has no acknowledgement of them"
                                        : "the reviewer must compare them with the check image before approval"),
                        evidence("lowFields", new ArrayList<>(new TreeSet<>(p.lowOcrFields())),
                                "source", p.source(), "event", m.event())));
            }
        }
        return out;
    }
}
