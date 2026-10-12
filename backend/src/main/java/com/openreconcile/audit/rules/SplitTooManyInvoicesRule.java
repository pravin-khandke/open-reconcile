package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.allocationsFor;
import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** A payment split across more invoices than the configured maximum is likely a mistake or a manual link gone far. */
@Component
public class SplitTooManyInvoicesRule implements DeterministicRule {
    public static final String CODE = "SPLIT_TOO_MANY_INVOICES";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment split across too many invoices"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            int max = m.settings().maxSplitInvoices();
            for (SnapshotPayment p : m.payments()) {
                List<SnapshotAllocation> allocs = allocationsFor(m, p.id());
                long distinct = allocs.stream().map(SnapshotAllocation::invoiceId).distinct().count();
                if (distinct > max) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, p.id(), null, "",
                            "Payment split across too many invoices",
                            "payment " + p.id() + " is allocated to " + distinct + " invoices, more than the configured maximum of " + max,
                            evidence("invoiceCount", distinct, "maxSplitInvoices", max,
                                    "matchCase", m.matchCase())));
                }
            }
        }
        return out;
    }
}
