package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** A split match whose invoices do not add up to the payment (or a flagged split) needs a careful look. */
@Component
public class UnbalancedSplitRule implements DeterministicRule {
    public static final String CODE = "UNBALANCED_SPLIT";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Split match does not add up"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            if (!"SPLIT".equalsIgnoreCase(m.matchCase())) continue;
            BigDecimal tolerance = m.settings().amountTolerance();
            BigDecimal difference = nz(m.difference());
            if (m.warning() || difference.abs().compareTo(tolerance) > 0) {
                out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, null, null, "",
                        "Split match does not add up",
                        "split match has difference " + money(difference) + " " + m.payments().stream().findFirst()
                                .map(p -> p.currency()).orElse("") + (m.warning() ? " and is flagged with a warning" : ""),
                        evidence("matchCase", m.matchCase(), "difference", money(difference),
                                "warning", m.warning(), "tolerance", money(tolerance))));
            }
        }
        return out;
    }
}
