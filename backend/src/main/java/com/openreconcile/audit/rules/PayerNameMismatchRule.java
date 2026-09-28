package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.normalizeName;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import com.openreconcile.matching.JaroWinkler;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * When a payment has a payer name and its invoices have customer names, the payer should resemble at
 * least one of the customers. A very low similarity (below 0.65) can mean the payment was matched to
 * the wrong customer; it is reported as a warning for a person to check.
 */
@Component
public class PayerNameMismatchRule implements DeterministicRule {
    public static final String CODE = "PAYER_NAME_MISMATCH";
    static final double MIN_SIMILARITY = 0.65;

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payer name does not resemble the customer"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                String payer = normalizeName(p.payer());
                if (payer.isEmpty()) continue;
                List<SnapshotAllocation> allocs = RuleSupport.allocationsFor(m, p.id());
                if (allocs.isEmpty()) continue;
                double best = -1;
                String bestCustomer = null;
                Long bestInvoice = null;
                for (SnapshotAllocation a : allocs) {
                    SnapshotInvoice inv = RuleSupport.invoice(m, a.invoiceId());
                    if (inv == null || inv.customerName() == null) continue;
                    double score = JaroWinkler.similarity(payer, normalizeName(inv.customerName()));
                    if (score > best) {
                        best = score;
                        bestCustomer = inv.customerName();
                        bestInvoice = inv.id();
                    }
                }
                if (best >= 0 && best < MIN_SIMILARITY) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, m, p.id(), bestInvoice, "",
                            "Payer name does not resemble the customer",
                            "payer '" + p.payer() + "' has similarity " + String.format(java.util.Locale.ROOT, "%.2f", best)
                                    + " with customer '" + bestCustomer + "', below " + MIN_SIMILARITY
                                    + "; check that the right customer was matched",
                            evidence("payer", p.payer(), "customerName", bestCustomer,
                                    "similarity", String.format(java.util.Locale.ROOT, "%.4f", best),
                                    "threshold", MIN_SIMILARITY)));
                }
            }
        }
        return out;
    }
}
