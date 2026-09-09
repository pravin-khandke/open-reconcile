package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Looks across approved matches: the confirmed allocations to one invoice, over all proposals, may not
 * add up to more than the invoice amount. Two approved payments paying the same invoice is a critical
 * money error that a per-record check cannot see.
 */
@Component
public class InvoiceOverAllocatedRule implements DeterministicRule {
    public static final String CODE = "INVOICE_OVER_ALLOCATED";

    private record Part(MatchSnapshot snapshot, long paymentId, BigDecimal amount) {}

    @Override public String code() { return CODE; }
    @Override public String title() { return "Invoice received more than its amount"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        Map<Long, List<Part>> byInvoice = new LinkedHashMap<>();
        for (MatchSnapshot m : ctx.matches()) {
            if (!m.isApproved()) continue;
            for (SnapshotAllocation a : m.allocations()) {
                if (nz(a.amount()).signum() <= 0) continue;
                byInvoice.computeIfAbsent(a.invoiceId(), k -> new ArrayList<>()).add(new Part(m, a.paymentId(), a.amount()));
            }
        }
        List<FindingDraft> out = new ArrayList<>();
        for (Map.Entry<Long, List<Part>> e : byInvoice.entrySet()) {
            if (e.getValue().size() < 2) continue;
            SnapshotInvoice inv = null;
            MatchSnapshot sample = e.getValue().get(0).snapshot();
            for (Part p : e.getValue()) {
                inv = p.snapshot().invoice(e.getKey()).orElse(inv);
                sample = p.snapshot();
            }
            if (inv == null || inv.amount() == null) continue;
            BigDecimal total = RuleSupport.sum(e.getValue().stream().map(Part::amount).toList());
            BigDecimal tolerance = sample.settings().amountTolerance();
            if (total.compareTo(nz(inv.amount()).add(tolerance)) <= 0) continue;
            List<Long> paymentIds = e.getValue().stream().map(Part::paymentId).distinct().toList();
            List<Long> proposalIds = e.getValue().stream().map(p -> p.snapshot().proposalId()).distinct().toList();
            Map<Long, BigDecimal> perSnapshotPayment = new LinkedHashMap<>();
            for (Part p : e.getValue()) {
                perSnapshotPayment.merge(p.snapshot().historyId() * 1000000L + p.paymentId(), nz(p.amount()), BigDecimal::add);
            }
            List<Long> seen = new ArrayList<>();
            for (Part p : e.getValue()) {
                long key = p.snapshot().historyId() * 1000000L + p.paymentId();
                if (seen.contains(key)) continue;
                seen.add(key);
                out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, p.snapshot(), p.paymentId(), inv.id(), "",
                        "Invoice received more than its amount",
                        "approved allocations to invoice " + inv.number() + " add up to " + money(total) + " "
                                + inv.currency() + " but the invoice is only " + money(inv.amount())
                                + "; payments " + paymentIds + " in proposals " + proposalIds,
                        evidence("invoiceId", inv.id(), "invoiceNumber", inv.number(),
                                "invoiceAmount", money(inv.amount()), "allocatedTotal", money(total),
                                "currency", inv.currency(), "paymentIds", paymentIds, "proposalIds", proposalIds)));
            }
        }
        return out;
    }
}
