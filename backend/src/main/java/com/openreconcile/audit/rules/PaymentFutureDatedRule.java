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

/** A payment dated after the audit date is suspicious: banks do not credit a payment in the future. */
@Component
public class PaymentFutureDatedRule implements DeterministicRule {
    public static final String CODE = "PAYMENT_FUTURE_DATED";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment is dated in the future"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                if (p.date() != null && p.date().isAfter(ctx.today())) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, p.id(), null, "",
                            "Payment is dated in the future",
                            "payment " + p.id() + " is dated " + p.date() + " but the audit date is " + ctx.today(),
                            evidence("paymentDate", p.date().toString(), "auditDate", ctx.today().toString(),
                                    "source", p.source())));
                }
            }
        }
        return out;
    }
}
