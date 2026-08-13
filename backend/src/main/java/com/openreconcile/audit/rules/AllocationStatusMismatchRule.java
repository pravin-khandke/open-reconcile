package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/** An approved snapshot should hold CONFIRMED allocations and an open one PROPOSED allocations. */
@Component
public class AllocationStatusMismatchRule implements DeterministicRule {
    public static final String CODE = "ALLOCATION_STATUS_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Allocation status does not match the event"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            String expected = m.isApproved() ? "CONFIRMED" : "PROPOSED";
            for (SnapshotAllocation a : m.allocations()) {
                if (!expected.equalsIgnoreCase(a.status())) {
                    AuditSeverity severity = m.isApproved() ? AuditSeverity.CRITICAL : AuditSeverity.WARNING;
                    out.add(FindingDraft.deterministic(CODE, severity, m, a.paymentId(), a.invoiceId(), "",
                            "Allocation status does not match the event",
                            "event " + m.event() + " expects allocations to be " + expected + " but the allocation of payment "
                                    + a.paymentId() + " to invoice " + a.invoiceId() + " is " + a.status(),
                            evidence("event", m.event(), "expected", expected, "actual", a.status(),
                                    "paymentId", a.paymentId(), "invoiceId", a.invoiceId())));
                }
            }
        }
        return out;
    }
}
