package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.allocationsFor;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** A payment in a match with no invoice allocation at all cannot be approved; if it is, it is critical. */
@Component
public class MissingAllocationRule implements DeterministicRule {
    public static final String CODE = "MISSING_ALLOCATION";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Matched payment has no allocation"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                if (allocationsFor(m, p.id()).isEmpty()) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), null, "",
                            "Matched payment has no invoice allocation",
                            "payment " + p.id() + " is part of a " + m.event().toLowerCase()
                                    + " record but no invoice is linked to it",
                            RuleSupport.evidence("event", m.event(), "matchCase", m.matchCase(),
                                    "paymentAmount", RuleSupport.money(p.amount()))));
                }
            }
        }
        return out;
    }
}
