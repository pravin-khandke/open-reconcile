package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** Returns, reversals and debits must never be matched to invoices. A snapshot that does is critical. */
@Component
public class NonProposableMatchedRule implements DeterministicRule {
    public static final String CODE = "NON_PROPOSABLE_MATCHED";

    @Override public String code() { return CODE; }
    @Override public String title() { return "A return, reversal or debit is matched"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                if (p.returnEntry() || !p.proposable()) {
                    String what = p.returnEntry() ? "a return or reversal" : "not proposable (a debit or unreadable payment)";
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), null, "",
                            "A return, reversal or debit is matched",
                            "payment " + p.id() + " is " + what + " but appears in a " + m.event().toLowerCase()
                                    + " match",
                            evidence("returnEntry", p.returnEntry(), "proposable", p.proposable(),
                                    "source", p.source(), "status", p.status())));
                }
            }
        }
        return out;
    }
}
