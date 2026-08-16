package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.allocatedPerInvoice;
import static com.openreconcile.audit.rules.RuleSupport.allocationsFor;
import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Checks the sums of a match. Allocations of a payment may not exceed the payment. A payment that is
 * larger than what is allocated (an overpayment left unapplied) needs an explicit confirmation on
 * approval; without it an approved match is critical and a pending proposal is a warning. An approved
 * invoice that still has a remaining balance (an underpayment) also needs its confirmation.
 */
@Component
public class AmountMismatchRule implements DeterministicRule {
    public static final String CODE = "AMOUNT_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment and allocations differ"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            BigDecimal tolerance = m.settings().amountTolerance();
            for (SnapshotPayment p : m.payments()) {
                List<SnapshotAllocation> allocations = allocationsFor(m, p.id());
                BigDecimal allocated = RuleSupport.sum(allocations.stream().map(SnapshotAllocation::amount).toList());
                BigDecimal payment = nz(p.amount());
                BigDecimal over = payment.subtract(allocated);   // payment larger than allocations
                if (over.compareTo(tolerance) > 0) {
                    if (m.isApproved() && m.confirmedOverpayment()) continue;
                    AuditSeverity severity = m.isApproved() ? AuditSeverity.CRITICAL : AuditSeverity.WARNING;
                    out.add(FindingDraft.deterministic(CODE, severity, m, p.id(), null, "OVER",
                            "Payment is larger than its allocations",
                            "payment " + p.id() + " is " + money(payment) + " " + p.currency() + " but only "
                                    + money(allocated) + " is allocated; the difference is " + money(over)
                                    + (m.isApproved() ? " and no overpayment confirmation is recorded"
                                            : " and approval would need an overpayment confirmation"),
                            evidence("paymentAmount", money(payment), "allocated", money(allocated),
                                    "difference", money(over), "currency", p.currency())));
                } else if (over.negate().compareTo(tolerance) > 0) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), null, "EXCEEDS",
                            "Allocations exceed the payment",
                            "payment " + p.id() + " is " + money(payment) + " " + p.currency() + " but "
                                    + money(allocated) + " is allocated, " + money(over.negate()) + " too much",
                            evidence("paymentAmount", money(payment), "allocated", money(allocated),
                                    "excess", money(over.negate()), "currency", p.currency())));
                }
            }
            if (m.isApproved() && !m.confirmedUnderpayment()) {
                Map<Long, BigDecimal> perInvoice = allocatedPerInvoice(m);
                for (SnapshotInvoice inv : m.invoices()) {
                    BigDecimal left = nz(inv.remaining());
                    if (left.compareTo(tolerance) > 0) {
                        out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, null, inv.id(),
                                "UNDER:" + inv.id(),
                                "Invoice is left partly paid without confirmation",
                                "invoice " + inv.number() + " still has " + money(left) + " " + inv.currency()
                                        + " remaining after this approved match (allocated "
                                        + money(perInvoice.getOrDefault(inv.id(), BigDecimal.ZERO))
                                        + ") and no underpayment confirmation is recorded",
                                evidence("invoiceNumber", inv.number(), "remaining", money(left),
                                        "allocated", money(perInvoice.getOrDefault(inv.id(), BigDecimal.ZERO)))));
                    }
                }
            }
        }
        return out;
    }
}
