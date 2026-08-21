package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotAllocation;
import com.openreconcile.audit.SnapshotInvoice;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** A payment and the invoice it pays must be in the same currency. No conversion happens anywhere. */
@Component
public class CurrencyMismatchRule implements DeterministicRule {
    public static final String CODE = "CURRENCY_MISMATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment and invoice currencies differ"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotAllocation a : m.allocations()) {
                SnapshotPayment p = RuleSupport.payment(m, a.paymentId());
                SnapshotInvoice inv = RuleSupport.invoice(m, a.invoiceId());
                if (p == null || inv == null) continue;
                if (p.currency() == null || inv.currency() == null) continue;
                if (!Objects.equals(p.currency(), inv.currency())) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), inv.id(), "",
                            "Payment and invoice currencies differ",
                            "payment " + p.id() + " is in " + p.currency() + " but invoice " + inv.number()
                                    + " is in " + inv.currency(),
                            evidence("paymentCurrency", p.currency(), "invoiceCurrency", inv.currency(),
                                    "invoiceNumber", inv.number(), "allocation", RuleSupport.money(a.amount()))));
                }
            }
        }
        return out;
    }
}
