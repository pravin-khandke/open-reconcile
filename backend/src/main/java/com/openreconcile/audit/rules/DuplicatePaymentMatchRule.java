package com.openreconcile.audit.rules;

import static com.openreconcile.audit.rules.RuleSupport.evidence;

import com.openreconcile.audit.AuditContext;
import com.openreconcile.audit.AuditSeverity;
import com.openreconcile.audit.FindingDraft;
import com.openreconcile.audit.MatchSnapshot;
import com.openreconcile.audit.SnapshotPayment;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.springframework.stereotype.Component;

/**
 * A payment can belong to only one live proposal or approved match. Seeing the same payment id in two
 * active snapshots (different proposals) means the history or data is inconsistent; it is critical.
 */
@Component
public class DuplicatePaymentMatchRule implements DeterministicRule {
    public static final String CODE = "DUPLICATE_PAYMENT_MATCH";

    @Override public String code() { return CODE; }
    @Override public String title() { return "Payment appears in more than one active match"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        Map<Long, List<SnapshotPayment>> byPayment = new LinkedHashMap<>();
        Map<Long, Set<String>> proposals = new LinkedHashMap<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                byPayment.computeIfAbsent(p.id(), k -> new ArrayList<>()).add(p);
                proposals.computeIfAbsent(p.id(), k -> new LinkedHashSet<>())
                        .add(m.proposalId() == null ? "history:" + m.historyId() : "proposal:" + m.proposalId());
            }
        }
        List<FindingDraft> out = new ArrayList<>();
        for (Map.Entry<Long, List<SnapshotPayment>> e : byPayment.entrySet()) {
            Set<String> owners = proposals.get(e.getKey());
            long distinctProposals = owners.stream().filter(s -> s.startsWith("proposal:")).distinct().count();
            if (distinctProposals < 2) continue;
            List<String> sortedOwners = new ArrayList<>(new TreeSet<>(owners));
            for (MatchSnapshot m : ctx.matches()) {
                if (m.payment(e.getKey()).isEmpty()) continue;
                out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, e.getKey(), null, "",
                        "Payment appears in more than one active match",
                        "payment " + e.getKey() + " appears in active matches " + sortedOwners,
                        evidence("paymentId", e.getKey(), "owners", sortedOwners)));
            }
        }
        return out;
    }
}
