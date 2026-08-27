package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotInvoice;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * The same invoice number used on two different invoice ids (for example two customers each having an
 * invoice 1042) makes matching by invoice number ambiguous. Reported as a warning with both invoice ids.
 */
@Component
public class DuplicateInvoiceNumberRule implements DeterministicRule {
    public static final String CODE = "DUPLICATE_INVOICE_NUMBER";

    private record Use(MatchSnapshot snapshot, SnapshotInvoice invoice) {}

    @Override public String code() { return CODE; }
    @Override public String title() { return "Invoice number is used by different invoices"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        Map<String, List<Use>> byNumber = new LinkedHashMap<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotInvoice inv : m.invoices()) {
                if (inv.number() == null || inv.number().isBlank()) continue;
                String key = inv.number().trim().toLowerCase(Locale.ROOT);
                byNumber.computeIfAbsent(key, k -> new ArrayList<>()).add(new Use(m, inv));
            }
        }
        List<FindingDraft> out = new ArrayList<>();
        for (List<Use> uses : byNumber.values()) {
            Set<Long> ids = new LinkedHashSet<>();
            for (Use u : uses) ids.add(u.invoice().id());
            if (ids.size() < 2) continue;
            List<String> customers = uses.stream().map(u -> u.invoice().customerName()).distinct().toList();
            for (Use u : uses) {
                out.add(FindingDraft.deterministic(CODE, AuditSeverity.WARNING, u.snapshot(), null,
                        u.invoice().id(), "",
                        "Invoice number is used by different invoices",
                        "invoice number " + u.invoice().number() + " is used by invoice ids " + ids
                                + " (customers " + customers + "), so matching by number is ambiguous",
                        evidence("invoiceNumber", u.invoice().number(), "invoiceIds", new ArrayList<>(ids),
                                "customerNames", customers)));
            }
        }
        return out;
    }
}
