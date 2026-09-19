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

/** A payment whose amount or date could not be read needs manual entry and must not be matched until filled in. */
@Component
public class ManualEntryMatchedRule implements DeterministicRule {
    public static final String CODE = "MANUAL_ENTRY_MATCHED";

    @Override public String code() { return CODE; }
    @Override public String title() { return "A payment needing manual entry is matched"; }

    @Override
    public List<FindingDraft> evaluate(AuditContext ctx) {
        List<FindingDraft> out = new ArrayList<>();
        for (MatchSnapshot m : ctx.matches()) {
            for (SnapshotPayment p : m.payments()) {
                if (p.needsManualEntry()) {
                    out.add(FindingDraft.deterministic(CODE, AuditSeverity.CRITICAL, m, p.id(), null, "",
                            "A payment needing manual entry is matched",
                            "payment " + p.id() + " still needs manual entry of its amount or date but is in a "
                                    + m.event().toLowerCase() + " match",
                            evidence("source", p.source(), "amount", RuleSupport.money(p.amount()),
                                    "date", p.date() == null ? null : p.date().toString())));
                }
            }
        }
        return out;
    }
}
