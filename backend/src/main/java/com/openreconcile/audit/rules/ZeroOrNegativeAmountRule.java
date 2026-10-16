package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;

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
import org.springframework.stereotype.Component;

/** Payments, allocations and invoices in a match must be positive amounts. Zero or negative is a data error. */
@Component
public class ZeroOrNegativeAmountRule implements DeterministicRule {
    public static final String CODE = "ZERO_OR_NEGATIVE_AMOUNT";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Zero or negative amount in a match"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                if (p.amount() == null || p.amount().signum() <= 0) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), null, "payment:" + p.id(),
                            "Payment amount is zero or negative",
                            "payment " + p.id() + " in this match has amount " + money(p.amount()) + " " + p.currency(),
                            evidence("kind", "payment", "amount", money(p.amount()), "currency", p.currency())));
                }
            }
            for (SnapshotAllocation a : m.allocations()) {
                if (a.amount() == null || a.amount().signum() <= 0) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, a.paymentId(), a.invoiceId(),
                            "allocation:" + a.paymentId() + ":" + a.invoiceId(),
                            "Allocation amount is zero or negative",
                            "the allocation of payment " + a.paymentId() + " to invoice " + a.invoiceId()
                                    + " has amount " + money(a.amount()),
                            evidence("kind", "allocation", "paymentId", a.paymentId(), "invoiceId", a.invoiceId(),
                                    "amount", money(a.amount()))));
                }
            }
            for (SnapshotInvoice inv : m.invoices()) {
                if (inv.amount() == null || inv.amount().signum() <= 0) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, null, inv.id(), "invoice:" + inv.id(),
                            "Invoice amount is zero or negative",
                            "invoice " + inv.number() + " in this match has amount " + money(inv.amount()) + " " + inv.currency(),
                            evidence("kind", "invoice", "invoiceNumber", inv.number(), "amount", money(inv.amount()))));
                }
            }
        }
        return out;
    }
}
