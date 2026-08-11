package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;
import static com.openreconcile.audit.rules.RuleSupport.money;
import static com.openreconcile.audit.rules.RuleSupport.nz;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotInvoice;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** The allocations of one match to an invoice may never add up to more than the invoice amount. */
@Component
public class AllocationExceedsInvoiceRule implements DeterministicRule {
    public static final String CODE = "ALLOCATION_EXCEEDS_INVOICE";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Allocations exceed the invoice amount"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            BigDecimal tolerance = m.settings().amountTolerance();
            Map<Long, BigDecimal> perInvoice = RuleSupport.allocatedPerInvoice(m);
            for (Map.Entry<Long, BigDecimal> e : perInvoice.entrySet()) {
                SnapshotInvoice inv = RuleSupport.invoice(m, e.getKey());
                if (inv == null || inv.amount() == null) continue;
                if (e.getValue().compareTo(nz(inv.amount()).add(tolerance)) > 0) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, null, inv.id(), "",
                            "Allocations exceed the invoice amount",
                            "allocations to invoice " + inv.number() + " add up to " + money(e.getValue()) + " "
                                    + inv.currency() + " but the invoice is only " + money(inv.amount()),
                            evidence("invoiceNumber", inv.number(), "invoiceAmount", money(inv.amount()),
                                    "allocated", money(e.getValue()), "currency", inv.currency())));
                }
            }
        }
        return out;
    }
}
